package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.StartGrid;
import pl.barbershopproject.barbershop.appointment.MonthlyAppointmentAvailability.Status;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.SLOT_UNIT_MINUTES;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Coordinates availability reads and atomic reservations for one chair.
 * Both paths apply the same salon-local schedule and unit boundaries via {@link AppointmentTimeRules}.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AppointmentAvailabilityService implements AppointmentReservation {

    private static final int LIMITED_CAPACITY = 2;
    private static final int NEXT_SEARCH_DAYS = 90;
    private static final String OWNER = " WHERE id_order = ? OR id_guest_order = ?";
    private final AppointmentSlotRepository slots;
    private final JdbcTemplate jdbc;
    private final AppointmentTimeRules timeRules;
    private final OfferQuery offers;
    private final AppointmentBookingPolicy bookingPolicy;

    /**
     * @param offerId service whose duration and buffer must fit
     * @param date salon-local day, through the end of next year inclusive
     * @return public quarter-hour starts with their availability
     * @throws IllegalArgumentException for a past day or a day beyond the booking horizon
     */
    @Transactional(readOnly = true)
    public AppointmentAvailability availability(long offerId, LocalDate date) {
        var window = bookingPolicy.currentWindow();
        window.validateBookingDate(date);
        LocalDateTime now = window.now();
        if (date.isBefore(now.toLocalDate())) {
            throw new IllegalArgumentException("Data wizyty nie może być przeszła");
        }
        Offer offer = offers.getRequiredOffer(offerId);
        boolean closed = timeRules.isClosed(date);
        Set<LocalDateTime> occupied = closed ? Set.of() : occupiedUnits(date, date.plusDays(1));
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());
        List<AppointmentAvailability.Slot> starts = dailySlots(date, occupiedMinutes, now, occupied, StartGrid.CUSTOMER);
        return new AppointmentAvailability(offerId, date, BUSINESS_ZONE.getId(),
                StartGrid.CUSTOMER.stepMinutes, closed, starts);
    }

    public record AdminAvailability(Long offerId, LocalDate date, String timeZone, int intervalMinutes,
                                    boolean closed, List<AppointmentAvailability.Slot> slots,
                                    MonthlyAppointmentAvailability.Start nearest) {}

    /**
     * @param offerId optional service, omitted for a single five-minute unit
     * @param date first day in salon time, within the inclusive booking horizon
     * @param includeNext search up to 90 days from this date, including the first day
     * @return administrator starts and the optional nearest available start
     * @throws IllegalArgumentException for an invalid day or a search without a service
     */
    @Transactional(readOnly = true)
    public AdminAvailability adminAvailability(Long offerId, LocalDate date, boolean includeNext) {
        var window = bookingPolicy.currentWindow();
        window.validateBookingDate(date);
        LocalDateTime now = window.now();
        if (date.isBefore(now.toLocalDate()) || (includeNext && offerId == null)) {
            throw new IllegalArgumentException("Invalid appointment availability date or offer");
        }
        Offer offer = offerId == null ? null : offers.getRequiredOffer(offerId);
        int occupiedMinutes = offer == null ? SLOT_UNIT_MINUTES
                : AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());
        boolean closed = timeRules.isClosed(date);
        LocalDate searchEndExclusive = includeNext ? nearestSearchEnd(date, window) : date.plusDays(1);
        Set<LocalDateTime> occupied = !includeNext && closed ? Set.of() : occupiedUnits(date, searchEndExclusive);
        List<AppointmentAvailability.Slot> starts = dailySlots(date, occupiedMinutes, now, occupied, StartGrid.SLOT);
        LocalDateTime nearest = includeNext
                ? firstAvailableStart(date, searchEndExclusive, occupiedMinutes, now, occupied, StartGrid.SLOT)
                : null;
        return new AdminAvailability(offerId, date, BUSINESS_ZONE.getId(),
                StartGrid.SLOT.stepMinutes, closed, starts, toStartResponse(nearest));
    }

    /** One offer read and one covering range scan, regardless of the month's day count. */
    @Transactional(readOnly = true)
    public MonthlyAppointmentAvailability monthlyAvailability(long offerId, YearMonth month) {
        return monthlyAvailability(offerId, month, false);
    }

    /**
     * Counts all available starts, including overlapping alternatives. The daily status reflects
     * how many visits can fit independently. The month and optional search share one occupancy read.
     *
     * @param offerId selected service
     * @param month salon month up to and including December of next year
     * @param includeNext also search from today for up to 90 days, only for the current month
     * @return daily counts and capacity statuses, with an optional nearest-start search
     * @throws IllegalArgumentException for an unsupported month or search
     */
    @Transactional(readOnly = true)
    public MonthlyAppointmentAvailability monthlyAvailability(long offerId, YearMonth month, boolean includeNext) {
        var window = bookingPolicy.currentWindow();
        window.validateBookingMonth(month);
        LocalDateTime now = window.now();
        YearMonth currentMonth = YearMonth.from(now);
        if (month.isBefore(currentMonth)) {
            throw new IllegalArgumentException("Invalid availability month");
        }
        if (includeNext && !month.equals(currentMonth)) {
            throw new IllegalArgumentException("Nearest availability requires the current salon month");
        }
        Offer offer = offers.getRequiredOffer(offerId);
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());
        LocalDate today = now.toLocalDate();
        LocalDate monthEndExclusive = month.atEndOfMonth().plusDays(1);
        LocalDate searchEndExclusive = includeNext ? nearestSearchEnd(today, window) : monthEndExclusive;
        LocalDate firstDate = month.equals(currentMonth) ? today : month.atDay(1);
        Set<LocalDateTime> occupied = occupiedUnits(firstDate, searchEndExclusive);

        var days = new ArrayList<MonthlyAppointmentAvailability.Day>(month.lengthOfMonth());
        LocalDateTime nearest = null;
        for (LocalDate date = month.atDay(1); date.isBefore(monthEndExclusive); date = date.plusDays(1)) {
            if (date.isBefore(today)) {
                days.add(new MonthlyAppointmentAvailability.Day(date, Status.PAST, 0));
                continue;
            }
            List<LocalDateTime> starts = timeRules.availableStarts(date, occupiedMinutes, now, occupied, StartGrid.CUSTOMER)
                    .toList();
            if (includeNext && nearest == null && !starts.isEmpty()) {
                nearest = starts.getFirst();
            }
            Status status = dayStatus(date, starts, occupiedMinutes);
            days.add(new MonthlyAppointmentAvailability.Day(date, status, starts.size()));
        }

        // Only search the remaining days if the current month had no available start.
        if (includeNext && nearest == null) {
            nearest = firstAvailableStart(monthEndExclusive, searchEndExclusive, occupiedMinutes, now, occupied,
                    StartGrid.CUSTOMER);
        }
        var next = includeNext ? new MonthlyAppointmentAvailability.NextAvailability(
                today, searchEndExclusive.minusDays(1), toStartResponse(nearest)) : null;
        return new MonthlyAppointmentAvailability(offerId, month.toString(), BUSINESS_ZONE.getId(), days, next);
    }

    /** Classifies today or a future day using the capacity of chronologically ordered starts. */
    private Status dayStatus(LocalDate date, List<LocalDateTime> starts, int occupiedMinutes) {
        if (starts.isEmpty()) {
            return timeRules.isClosed(date) ? Status.CLOSED : Status.FULL;
        }
        int capacity = AppointmentTimeRules.independentCapacity(starts, occupiedMinutes);
        return capacity <= LIMITED_CAPACITY ? Status.LIMITED : Status.AVAILABLE;
    }

    /** Searches the loaded half-open range in salon time, stopping at the first feasible start. */
    private LocalDateTime firstAvailableStart(LocalDate from, LocalDate toExclusive, int occupiedMinutes,
                                              LocalDateTime now, Set<LocalDateTime> occupied, StartGrid grid) {
        return from.datesUntil(toExclusive)
                .flatMap(date -> timeRules.availableStarts(date, occupiedMinutes, now, occupied, grid))
                .findFirst()
                .orElse(null);
    }

    private static MonthlyAppointmentAvailability.Start toStartResponse(LocalDateTime start) {
        return start == null ? null
                : new MonthlyAppointmentAvailability.Start(start.toLocalDate(), start.toLocalTime().toString());
    }

    private Set<LocalDateTime> occupiedUnits(LocalDate from, LocalDate toExclusive) {
        var range = new AppointmentDateRange(from, toExclusive);
        return new HashSet<>(slots.occupiedBetween(range.from().atStartOfDay(), range.toExclusive().atStartOfDay()));
    }

    /** Both the 90th day and the last bookable day are eligible starts. */
    private static LocalDate nearestSearchEnd(LocalDate from, AppointmentBookingPolicy.BookingWindow bookingWindow) {
        LocalDate searchEndExclusive = from.plusDays(NEXT_SEARCH_DAYS);
        LocalDate horizonEndExclusive = bookingWindow.lastBookableDate().plusDays(1);
        return searchEndExclusive.isBefore(horizonEndExclusive) ? searchEndExclusive : horizonEndExclusive;
    }

    /** Keeps unavailable grid times in the response for both customer and administrator previews. */
    private List<AppointmentAvailability.Slot> dailySlots(LocalDate date, int occupiedMinutes, LocalDateTime now,
                                                         Set<LocalDateTime> occupied, StartGrid grid) {
        return timeRules.candidateStarts(date, grid)
                .map(start -> {
                    boolean available = timeRules.isAvailable(start, occupiedMinutes, now, occupied, grid);
                    return new AppointmentAvailability.Slot(start.toLocalTime().toString(), available);
                })
                .toList();
    }

    @Override
    public void reserveSlot(OrderUpdateTarget order, AppointmentBookingPolicy.BookingWindow bookingWindow) {
        reserve(order, bookingWindow, StartGrid.CUSTOMER);
    }

    @Override
    public void reserveAdminSlot(OrderUpdateTarget order, AppointmentBookingPolicy.BookingWindow bookingWindow) {
        reserve(order, bookingWindow, StartGrid.SLOT);
    }

    private void reserve(OrderUpdateTarget order, AppointmentBookingPolicy.BookingWindow bookingWindow,
                         StartGrid startGrid) {
        LocalDateTime start = order.getVisitDate();
        if (start == null) {
            throw new IllegalArgumentException("Termin wizyty jest wymagany");
        }
        bookingWindow.validateBookingDate(start.toLocalDate());
        List<LocalDateTime> required = requiredUnits(start, order.getBookedOffer(), startGrid, bookingWindow.now());
        insert(Owner.of(order), required, start);
    }

    /** The caller locks payment then order. Keep overlapping units and claim additions before deleting. */
    @Override
    public void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                                      OrderStatus targetStatus, boolean offerChanged) {
        var window = bookingPolicy.currentWindow();
        window.validateStartChange(order.getVisitDate(), targetVisitDate);
        updateUnits(order, targetVisitDate, targetStatus, offerChanged, StartGrid.CUSTOMER, window.now());
    }

    @Override
    public void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                                 OrderStatus targetStatus, boolean offerChanged) {
        var window = bookingPolicy.currentWindow();
        window.validateStartChange(order.getVisitDate(), targetVisitDate);
        if (!order.getVisitDate().equals(targetVisitDate)) {
            var payment = order.getPayment();
            boolean refund = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM payment_refund WHERE id_payment = ?)", Boolean.class, payment.getIdPayment()));
            String reason = ReschedulingPolicy.restriction(order.getOrderStatus(), order.getVisitDate(), window.now(),
                    payment.getPaymentMethod(), payment.getPaymentStatus(), refund);
            if (reason != null) throw new ReschedulingPolicy.Conflict(reason);
        }
        updateUnits(order, targetVisitDate, targetStatus, offerChanged, StartGrid.SLOT, window.now());
    }

    private void updateUnits(OrderUpdateTarget order, LocalDateTime targetVisitDate, OrderStatus targetStatus,
                             boolean offerChanged, StartGrid startGrid, LocalDateTime now) {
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
        StartGrid effectiveGrid = retainedStart ? StartGrid.SLOT : startGrid;
        List<LocalDateTime> required = requiredUnits(targetVisitDate, order.getBookedOffer(), effectiveGrid, now);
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

    /**
     * Finds alternative starts without blocking units owned by the appointment being moved.
     * A snapshot describes the required duration, not ownership of the units inside its old interval.
     * The current start is not a move. Availability is rechecked when the move is saved.
     *
     * @param visit verified calendar details identifying the order and its type, possibly predating the horizon rule
     * @param from first requested salon date
     * @param to exclusive upper bound, at most one day past the last bookable date
     * @param next also find the nearest start within 90 days and the booking horizon
     * @return possible new starts on the administrator grid
     * @throws IllegalArgumentException for an invalid range or a target day beyond the horizon
     * @throws ReschedulingPolicy.Conflict if this visit cannot be moved
     */
    @Transactional(readOnly = true)
    public MoveAvailability moveAvailability(AppointmentCalendarDetailsResponse visit, LocalDate from,
                                             LocalDate to, boolean next) {
        if (!visit.canReschedule()) throw new ReschedulingPolicy.Conflict(visit.restriction());
        var window = bookingPolicy.currentWindow();
        if (from != null) window.validateBookingDate(from);
        var requested = new AppointmentDateRange(from, to);
        requested.validateCalendarLength();
        window.validateBookingDate(requested.toExclusive().minusDays(1));
        AppointmentDateRange searchRange = next
                ? new AppointmentDateRange(from, nearestSearchEnd(from, window)) : requested;
        LocalDateTime now = window.now();
        Owner excludedOwner = Owner.of(visit);
        Set<LocalDateTime> occupied = new HashSet<>(slots.occupiedStartsBetweenExcludingOwner(
                searchRange.from().atStartOfDay(), searchRange.toExclusive().atStartOfDay(),
                excludedOwner.orderId(), excludedOwner.guestId()));
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(visit.durationMinutes(), visit.bufferMinutes());
        var starts = new ArrayList<LocalDateTime>();
        LocalDateTime nearest = null;
        for (LocalDate day = from; day.isBefore(searchRange.toExclusive()); day = day.plusDays(1)) {
            List<LocalDateTime> available = timeRules.candidateStarts(day, StartGrid.SLOT)
                    .filter(time -> !time.equals(visit.start()))
                    .filter(time -> timeRules.isAvailable(time, occupiedMinutes, now, occupied, StartGrid.SLOT))
                    .toList();
            if (day.isBefore(to)) starts.addAll(available);
            if (next && nearest == null && !available.isEmpty()) nearest = available.getFirst();
            if (nearest != null && !day.plusDays(1).isBefore(to)) break;
        }
        return new MoveAvailability(BUSINESS_ZONE.getId(), StartGrid.SLOT.stepMinutes,
                visit.durationMinutes(), visit.bufferMinutes(), visit.version(), starts, nearest);
    }

    /** The write path needs a mutable list so a move can retain shared units without reinserting them. */
    private List<LocalDateTime> requiredUnits(LocalDateTime start, BookedOffer snapshot,
                                             StartGrid grid, LocalDateTime now) {
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(
                snapshot.getDurationMinutes(), snapshot.getBufferMinutes());
        if (!timeRules.fitsSchedule(start, occupiedMinutes, now, grid)) {
            throw new IllegalArgumentException("Wybierz przyszły termin zgodny z siatką godzin pracy salonu");
        }
        return AppointmentTimeRules.unitStarts(start, occupiedMinutes).collect(Collectors.toCollection(ArrayList::new));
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
        /** Calendar details supply a typed calendar ID (type:orderId), never a customer account ID. */
        static Owner of(AppointmentCalendarDetailsResponse visit) {
            String calendarId = visit.id();
            long orderId = Long.parseLong(calendarId.substring(calendarId.indexOf(':') + 1));
            return switch (visit.customerType()) {
                case REGISTERED -> new Owner(orderId, null);
                case GUEST -> new Owner(null, orderId);
            };
        }

        static Owner of(OrderUpdateTarget order) {
            return switch (order) {
                case Order registered -> new Owner(registered.getIdOrder(), null);
                case GuestOrder guest -> new Owner(null, guest.getIdGuestOrder());
                default -> throw new IllegalArgumentException("Nieznany typ zamówienia");
            };
        }
    }
}
