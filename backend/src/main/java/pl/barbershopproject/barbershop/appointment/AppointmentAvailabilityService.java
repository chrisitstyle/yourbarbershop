package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Reads an availability snapshot and atomically claims the service and buffer for one chair. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AppointmentAvailabilityService implements AppointmentReservation {

    private static final int UNIT = 5;
    private static final int INTERVAL = 15;
    private static final int LIMITED_CAPACITY = 2;
    private static final int NEXT_SEARCH_DAYS = 90;
    private static final LocalDate LAST_SUPPORTED_DATE = LocalDate.of(9999, 12, 31);
    private static final String OWNER = " WHERE id_order = ? OR id_guest_order = ?";
    private final AppointmentSlotRepository slots;
    private final JdbcTemplate jdbc;
    private final SalonOpeningHoursService hours;
    private final OfferQuery offers;
    private final Clock clock;

    /** Reads the offer once and all occupied units in one indexed query on open days. */
    @Transactional(readOnly = true)
    public AppointmentAvailability availability(long offerId, LocalDate date) {
        LocalDateTime now = now();
        if (date.isBefore(now.toLocalDate())) {
            throw new IllegalArgumentException("Data wizyty nie może być przeszła");
        }
        Offer offer = offers.getRequiredOffer(offerId);
        var day = hours.hoursFor(date);
        Set<LocalDateTime> occupied = day.closed() ? Set.of() : new HashSet<>(
                slots.occupiedBetween(date.atStartOfDay(), date.plusDays(1).atStartOfDay()));
        var starts = startsFor(date, offer.getDurationMinutes() + offer.getBufferMinutes(), now, occupied);
        return new AppointmentAvailability(offerId, date, BUSINESS_ZONE.getId(), INTERVAL, day.closed(), starts);
    }

    public record AdminAvailability(Long offerId, LocalDate date, String timeZone, int intervalMinutes,
                                    boolean closed, List<AppointmentAvailability.Slot> slots,
                                    MonthlyAppointmentAvailability.Start nearest) {}

    @Transactional(readOnly = true)
    public AdminAvailability adminAvailability(Long offerId, LocalDate date, boolean includeNext) {
        LocalDateTime now = now();
        if (date.isBefore(now.toLocalDate()) || !date.isBefore(LAST_SUPPORTED_DATE)
                || (includeNext && (offerId == null || date.isAfter(LAST_SUPPORTED_DATE.minusDays(NEXT_SEARCH_DAYS))))) {
            throw new IllegalArgumentException("Invalid appointment availability date or offer");
        }
        Offer offer = offerId == null ? null : offers.getRequiredOffer(offerId);
        int minutes = offer == null ? UNIT : offer.getDurationMinutes() + offer.getBufferMinutes();
        var day = hours.hoursFor(date);
        int days = includeNext ? NEXT_SEARCH_DAYS : 1;
        Set<LocalDateTime> occupied = !includeNext && day.closed() ? Set.of() : new HashSet<>(
                slots.occupiedBetween(date.atStartOfDay(), date.plusDays(days).atStartOfDay()));
        var starts = candidateStarts(date, UNIT)
                .map(start -> new AppointmentAvailability.Slot(start.toLocalTime().toString(),
                        isAvailable(start, minutes, now, occupied, UNIT)))
                .toList();
        var nearest = includeNext ? date.datesUntil(date.plusDays(days))
                .flatMap(dayDate -> candidateStarts(dayDate, UNIT))
                .filter(start -> isAvailable(start, minutes, now, occupied, UNIT))
                .findFirst()
                .map(start -> new MonthlyAppointmentAvailability.Start(start.toLocalDate(), start.toLocalTime().toString()))
                .orElse(null) : null;
        return new AdminAvailability(offerId, date, BUSINESS_ZONE.getId(), UNIT, day.closed(), starts, nearest);
    }

    /** One offer read and one covering range scan, regardless of the month's day count. */
    @Transactional(readOnly = true)
    public MonthlyAppointmentAvailability monthlyAvailability(long offerId, YearMonth month) {
        return monthlyAvailability(offerId, month, false);
    }

    @Transactional(readOnly = true)
    public MonthlyAppointmentAvailability monthlyAvailability(long offerId, YearMonth month, boolean includeNext) {
        LocalDateTime now = now();
        YearMonth currentMonth = YearMonth.from(now);
        if (month.isBefore(currentMonth) || month.getYear() < 1 || month.getYear() > 9999) {
            throw new IllegalArgumentException("Invalid availability month");
        }
        if (includeNext && !month.equals(currentMonth)) {
            throw new IllegalArgumentException("Nearest availability requires the current salon month");
        }
        Offer offer = offers.getRequiredOffer(offerId);
        int minutes = offer.getDurationMinutes() + offer.getBufferMinutes();
        LocalDate today = now.toLocalDate();
        LocalDate through = includeNext ? today.plusDays(NEXT_SEARCH_DAYS - 1) : month.atEndOfMonth();
        if (through.isAfter(LAST_SUPPORTED_DATE)) through = LAST_SUPPORTED_DATE;
        LocalDate firstDate = month.equals(currentMonth) ? today : month.atDay(1);
        LocalDateTime end = through.equals(LAST_SUPPORTED_DATE)
                ? through.atTime(23, 59, 59) : through.plusDays(1).atStartOfDay();
        var occupied = new HashSet<>(slots.occupiedBetween(firstDate.atStartOfDay(), end));
        var days = new ArrayList<MonthlyAppointmentAvailability.Day>();
        MonthlyAppointmentAvailability.Start nearest = null;
        for (int number = 1; number <= month.lengthOfMonth(); number++) {
            LocalDate date = month.atDay(number);
            var status = MonthlyAppointmentAvailability.Status.PAST;
            int count = 0;
            if (!date.isBefore(now.toLocalDate())) {
                var starts = startsFor(date, minutes, now, occupied).stream()
                        .filter(AppointmentAvailability.Slot::available).toList();
                count = starts.size();
                if (includeNext && nearest == null && !starts.isEmpty()) {
                    nearest = new MonthlyAppointmentAvailability.Start(date, starts.getFirst().time());
                }
                int capacity = 0;
                LocalTime nextStart = null;
                for (var slot : starts) {
                    LocalTime start = LocalTime.parse(slot.time());
                    if (nextStart == null || !start.isBefore(nextStart)) {
                        capacity++;
                        nextStart = start.plusMinutes(minutes);
                    }
                }
                status = hours.hoursFor(date).closed() ? MonthlyAppointmentAvailability.Status.CLOSED
                        : count == 0 ? MonthlyAppointmentAvailability.Status.FULL
                        : capacity <= LIMITED_CAPACITY ? MonthlyAppointmentAvailability.Status.LIMITED
                        : MonthlyAppointmentAvailability.Status.AVAILABLE;
            }
            days.add(new MonthlyAppointmentAvailability.Day(date, status, count));
        }
        if (includeNext && nearest == null) {
            nearest = month.atEndOfMonth().plusDays(1).datesUntil(through.plusDays(1))
                    .flatMap(date -> candidateStarts(date).filter(start -> isAvailable(start, minutes, now, occupied)))
                    .findFirst()
                    .map(start -> new MonthlyAppointmentAvailability.Start(start.toLocalDate(), start.toLocalTime().toString()))
                    .orElse(null);
        }
        var next = includeNext ? new MonthlyAppointmentAvailability.NextAvailability(today, through, nearest) : null;
        return new MonthlyAppointmentAvailability(offerId, month.toString(), BUSINESS_ZONE.getId(), days, next);
    }

    private List<AppointmentAvailability.Slot> startsFor(LocalDate date, int minutes, LocalDateTime now,
                                                        Set<LocalDateTime> occupied) {
        return candidateStarts(date)
                .map(start -> new AppointmentAvailability.Slot(start.toLocalTime().toString(),
                        isAvailable(start, minutes, now, occupied)))
                .toList();
    }

    private Stream<LocalDateTime> candidateStarts(LocalDate date) {
        return candidateStarts(date, INTERVAL);
    }

    private Stream<LocalDateTime> candidateStarts(LocalDate date, int startGrid) {
        var day = hours.hoursFor(date);
        if (day.closed()) return Stream.empty();
        LocalDateTime first = date.atTime(day.open());
        LocalDateTime closing = date.atTime(day.close());
        return Stream.iterate(first.plusMinutes((startGrid - first.getMinute() % startGrid) % startGrid),
                start -> start.isBefore(closing), start -> start.plusMinutes(startGrid));
    }

    private boolean isAvailable(LocalDateTime start, int minutes, LocalDateTime now, Set<LocalDateTime> occupied) {
        return isAvailable(start, minutes, now, occupied, INTERVAL);
    }

    private boolean isAvailable(LocalDateTime start, int minutes, LocalDateTime now,
                                Set<LocalDateTime> occupied, int startGrid) {
        return fits(start, minutes, now, startGrid) && units(start, minutes).stream().noneMatch(occupied::contains);
    }

    @Override
    public void reserveSlot(OrderUpdateTarget order) {
        var required = requiredUnits(order.getVisitDate(), order.getBookedOffer(), INTERVAL);
        insert(Owner.of(order), required, order.getVisitDate());
    }

    @Override
    public void reserveAdminSlot(OrderUpdateTarget order) {
        var required = requiredUnits(order.getVisitDate(), order.getBookedOffer(), UNIT);
        insert(Owner.of(order), required, order.getVisitDate());
    }

    /** The caller locks payment then order. Keep overlapping units and claim additions before deleting. */
    @Override
    public void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                                      OrderStatus targetStatus, boolean offerChanged) {
        updateUnits(order, targetVisitDate, targetStatus, offerChanged, INTERVAL);
    }

    @Override
    public void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                                 OrderStatus targetStatus, boolean offerChanged) {
        if (!order.getVisitDate().equals(targetVisitDate)) {
            var payment = order.getPayment();
            boolean refund = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM payment_refund WHERE id_payment = ?)", Boolean.class, payment.getIdPayment()));
            String reason = ReschedulingPolicy.restriction(order.getOrderStatus(), order.getVisitDate(), now(),
                    payment.getPaymentMethod(), payment.getPaymentStatus(), refund);
            if (reason != null) throw new ReschedulingPolicy.Conflict(reason);
        }
        updateUnits(order, targetVisitDate, targetStatus, offerChanged, UNIT);
    }

    private void updateUnits(OrderUpdateTarget order, LocalDateTime targetVisitDate, OrderStatus targetStatus,
                             boolean offerChanged, int startGrid) {
        if (targetStatus == OrderStatus.ANULOWANE) {
            releaseIfReserved(order);
            return;
        }
        if (!offerChanged && order.getOrderStatus() != OrderStatus.ANULOWANE
                && order.getVisitDate().equals(targetVisitDate)) {
            return;
        }
        boolean retainedStart = order.getOrderStatus() != OrderStatus.ANULOWANE
                && order.getVisitDate().equals(targetVisitDate);
        var required = requiredUnits(targetVisitDate, order.getBookedOffer(), retainedStart ? UNIT : startGrid);
        Owner owner = Owner.of(order);
        Set<LocalDateTime> obsolete = new HashSet<>(jdbc.query(
                "SELECT visit_date FROM appointment_slot" + OWNER + " FOR UPDATE",
                (rs, row) -> rs.getObject(1, LocalDateTime.class), owner.orderId(), owner.guestId()));
        required.removeIf(obsolete::remove);
        insert(owner, required, targetVisitDate);
        if (!obsolete.isEmpty()) {
            jdbc.batchUpdate("DELETE FROM appointment_slot WHERE visit_date = ? AND (id_order = ? OR id_guest_order = ?)",
                    obsolete, obsolete.size(), (ps, time) -> {
                        ps.setObject(1, time);
                        ps.setObject(2, owner.orderId());
                        ps.setObject(3, owner.guestId());
                    });
        }
    }

    @Override
    public void releaseIfReserved(OrderUpdateTarget order) {
        if (order.getOrderStatus() != OrderStatus.ANULOWANE) {
            Owner owner = Owner.of(order);
            jdbc.update("DELETE FROM appointment_slot" + OWNER, owner.orderId(), owner.guestId());
        }
    }

    public record MoveAvailability(String timeZone, int intervalMinutes, int durationMinutes, int bufferMinutes,
                                   long version, List<LocalDateTime> starts, LocalDateTime nearest) {}

    @Transactional(readOnly = true)
    public MoveAvailability moveAvailability(AppointmentCalendarDetailsResponse visit, LocalDate from,
                                             LocalDate to, boolean next) {
        if (!visit.canReschedule()) throw new ReschedulingPolicy.Conflict(visit.restriction());
        if (from == null || to == null || !from.isBefore(to) || to.isAfter(from.plusDays(42))
                || from.getYear() < 1000 || from.getYear() > 9998) {
            throw new IllegalArgumentException("Invalid range");
        }
        LocalDate limit = next ? from.plusDays(NEXT_SEARCH_DAYS) : to;
        var now = now();
        var occupied = new HashSet<>(slots.occupiedBetween(from.atStartOfDay(), limit.atStartOfDay()));
        int minutes = visit.durationMinutes() + visit.bufferMinutes();
        occupied.removeAll(units(visit.start(), minutes));
        var starts = new ArrayList<LocalDateTime>();
        LocalDateTime nearest = null;
        for (LocalDate day = from; day.isBefore(limit); day = day.plusDays(1)) {
            var available = candidateStarts(day, UNIT)
                    .filter(time -> !time.equals(visit.start()) && isAvailable(time, minutes, now, occupied, UNIT))
                    .toList();
            if (day.isBefore(to)) starts.addAll(available);
            if (next && nearest == null && !available.isEmpty()) nearest = available.getFirst();
            if (nearest != null && !day.plusDays(1).isBefore(to)) break;
        }
        return new MoveAvailability(BUSINESS_ZONE.getId(), UNIT, visit.durationMinutes(), visit.bufferMinutes(),
                visit.version(), starts, nearest);
    }

    private List<LocalDateTime> requiredUnits(LocalDateTime start, BookedOffer snapshot, int startGrid) {
        if (start == null) {
            throw new IllegalArgumentException("Termin wizyty jest wymagany");
        }
        int minutes = snapshot.getDurationMinutes() + snapshot.getBufferMinutes();
        if (!fits(start, minutes, now(), startGrid)) {
            throw new IllegalArgumentException("Wybierz przyszły termin zgodny z siatką godzin pracy salonu");
        }
        return units(start, minutes);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
    }

    private boolean fits(LocalDateTime start, int minutes, LocalDateTime now, int startGrid) {
        return start.isAfter(now) && start.getMinute() % startGrid == 0 && start.getSecond() == 0 && start.getNano() == 0
                && hours.isWithinOpeningHours(start, start.plusMinutes(minutes));
    }

    private static List<LocalDateTime> units(LocalDateTime start, int minutes) {
        var result = new ArrayList<LocalDateTime>(minutes / UNIT);
        for (int offset = 0; offset < minutes; offset += UNIT) {
            result.add(start.plusMinutes(offset));
        }
        return result;
    }

    private void insert(Owner owner, List<LocalDateTime> times, LocalDateTime start) {
        if (times.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate("INSERT INTO appointment_slot (visit_date, id_order, id_guest_order) VALUES (?, ?, ?)",
                    times, times.size(), (ps, time) -> {
                        ps.setObject(1, time);
                        ps.setObject(2, owner.orderId());
                        ps.setObject(3, owner.guestId());
                    });
        } catch (DuplicateKeyException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && sql.getErrorCode() == 1062
                    && sql.getMessage().contains("uq_appointment_slot_visit_date")) {
                throw new AppointmentSlotTakenException(start);
            }
            throw failure;
        }
    }

    private record Owner(Long orderId, Long guestId) {
        static Owner of(OrderUpdateTarget order) {
            return switch (order) {
                case Order registered -> new Owner(registered.getIdOrder(), null);
                case GuestOrder guest -> new Owner(null, guest.getIdGuestOrder());
                default -> throw new IllegalArgumentException("Nieznany typ zamówienia");
            };
        }
    }
}
