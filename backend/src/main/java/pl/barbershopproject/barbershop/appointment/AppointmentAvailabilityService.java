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

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Reads an availability snapshot and atomically claims the service and buffer for one chair. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AppointmentAvailabilityService implements AppointmentReservation {

    private static final int UNIT = 5;
    private static final int INTERVAL = 15;
    private static final int LIMITED_CAPACITY = 2;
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

    /** One offer read and one covering range scan, regardless of the month's day count. */
    @Transactional(readOnly = true)
    public MonthlyAppointmentAvailability monthlyAvailability(long offerId, YearMonth month) {
        LocalDateTime now = now();
        if (month.isBefore(YearMonth.from(now)) || month.getYear() < 1 || month.getYear() > 9999) {
            throw new IllegalArgumentException("Invalid availability month");
        }
        Offer offer = offers.getRequiredOffer(offerId);
        int minutes = offer.getDurationMinutes() + offer.getBufferMinutes();
        LocalDateTime end = month.equals(YearMonth.of(9999, 12))
                ? month.atEndOfMonth().atTime(23, 59, 59) : month.atEndOfMonth().plusDays(1).atStartOfDay();
        var occupied = new HashSet<>(slots.occupiedBetween(month.atDay(1).atStartOfDay(), end));
        var days = new ArrayList<MonthlyAppointmentAvailability.Day>();
        for (int number = 1; number <= month.lengthOfMonth(); number++) {
            LocalDate date = month.atDay(number);
            var status = MonthlyAppointmentAvailability.Status.PAST;
            int count = 0;
            if (!date.isBefore(now.toLocalDate())) {
                var starts = startsFor(date, minutes, now, occupied).stream()
                        .filter(AppointmentAvailability.Slot::available).toList();
                count = starts.size();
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
        return new MonthlyAppointmentAvailability(offerId, month.toString(), BUSINESS_ZONE.getId(), days);
    }

    private List<AppointmentAvailability.Slot> startsFor(LocalDate date, int minutes, LocalDateTime now,
                                                        Set<LocalDateTime> occupied) {
        var day = hours.hoursFor(date);
        var starts = new ArrayList<AppointmentAvailability.Slot>();
        if (!day.closed()) {
            LocalDateTime first = date.atTime(day.open());
            first = first.plusMinutes((INTERVAL - first.getMinute() % INTERVAL) % INTERVAL);
            for (var start = first; start.isBefore(date.atTime(day.close())); start = start.plusMinutes(INTERVAL)) {
                boolean available = fits(start, minutes, now) && units(start, minutes).stream().noneMatch(occupied::contains);
                starts.add(new AppointmentAvailability.Slot(start.toLocalTime().toString(), available));
            }
        }
        return starts;
    }

    @Override
    public void reserveSlot(OrderUpdateTarget order) {
        var required = requiredUnits(order.getVisitDate(), order.getBookedOffer(), INTERVAL);
        insert(Owner.of(order), required, order.getVisitDate());
    }

    /** The caller locks payment then order. Keep overlapping units and claim additions before deleting. */
    @Override
    public void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                                      OrderStatus targetStatus, boolean offerChanged) {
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
        var required = requiredUnits(targetVisitDate, order.getBookedOffer(), retainedStart ? UNIT : INTERVAL);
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

    private List<LocalDateTime> requiredUnits(LocalDateTime start, BookedOffer snapshot, int startGrid) {
        if (start == null) {
            throw new IllegalArgumentException("Termin wizyty jest wymagany");
        }
        int minutes = snapshot.getDurationMinutes() + snapshot.getBufferMinutes();
        if (!fits(start, minutes, now(), startGrid)) {
            throw new IllegalArgumentException("Wybierz przyszły termin co 15 minut w godzinach pracy salonu");
        }
        return units(start, minutes);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
    }

    private boolean fits(LocalDateTime start, int minutes, LocalDateTime now) {
        return fits(start, minutes, now, INTERVAL);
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
