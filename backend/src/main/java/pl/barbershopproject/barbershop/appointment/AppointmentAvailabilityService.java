package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.StartGrid;
import pl.barbershopproject.barbershop.appointment.dto.AdminAppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentSlotResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentStartResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.Day;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.NextAvailability;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.Status;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.SLOT_UNIT_MINUTES;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Reads availability for one chair in salon time. Each preview uses one booking window
 * and joins the caller's transaction or starts a read-only transaction. Results reflect
 * the observed occupancy and do not guarantee that a later reservation will succeed.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AppointmentAvailabilityService {

    private static final int MAX_LIMITED_CAPACITY = 2;
    private static final int NEXT_SEARCH_DAYS = 90;

    private final AppointmentSlotRepository slotRepository;
    private final AppointmentTimeRules appointmentTimeRules;
    private final OfferQuery offerQuery;
    private final AppointmentBookingPolicy appointmentBookingPolicy;

    /**
     * Lists daily customer starts, including unavailable alternatives.
     *
     * @param offerId service whose duration and buffer must fit
     * @param date salon-local day, through the end of next year inclusive
     * @return public quarter-hour starts with their availability
     * @throws InvalidAppointmentRequestException for a past or unsupported day or a day beyond the booking horizon
     * @throws OfferNotFoundException if the service does not exist
     */
    public AppointmentAvailabilityResponse availability(long offerId, LocalDate date) {
        BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        bookingWindow.validateBookingDate(date);
        LocalDateTime now = bookingWindow.now();
        if (date.isBefore(now.toLocalDate())) {
            throw new InvalidAppointmentRequestException("Data wizyty nie może być przeszła");
        }

        Offer offer = offerQuery.getRequiredOffer(offerId);
        boolean closed = appointmentTimeRules.isClosed(date);
        Set<LocalDateTime> occupiedStarts = closed ? Set.of() : loadOccupiedStarts(date, date.plusDays(1));
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());
        DailySlots dailySlots = buildDailySlots(date, occupiedMinutes, now, occupiedStarts, StartGrid.CUSTOMER);

        return new AppointmentAvailabilityResponse(offerId, date, BUSINESS_ZONE.getId(),
                StartGrid.CUSTOMER.stepMinutes, closed, dailySlots.slots());
    }

    /**
     * Without a selected service, availability covers only a single five-minute unit.
     *
     * @param offerId optional service, omitted for a single five-minute unit
     * @param date first day in salon time, within the inclusive booking horizon
     * @param includeNext search up to 90 days from this date, including the first day
     * @return administrator starts and the optional nearest available start
     * @throws InvalidAppointmentRequestException for an invalid day or a search without a service
     * @throws OfferNotFoundException if the selected service does not exist
     */
    public AdminAppointmentAvailabilityResponse adminAvailability(Long offerId, LocalDate date, boolean includeNext) {
        BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        bookingWindow.validateBookingDate(date);
        LocalDateTime now = bookingWindow.now();
        if (date.isBefore(now.toLocalDate()) || (includeNext && offerId == null)) {
            throw new InvalidAppointmentRequestException("Invalid appointment availability date or offer");
        }

        Offer offer = offerId == null ? null : offerQuery.getRequiredOffer(offerId);
        int occupiedMinutes = offer == null ? SLOT_UNIT_MINUTES
                : AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());

        boolean closed = appointmentTimeRules.isClosed(date);
        LocalDate searchEndExclusive = includeNext ? nearestSearchEndExclusive(date, bookingWindow) : date.plusDays(1);
        Set<LocalDateTime> occupiedStarts = !includeNext && closed
                ? Set.of() : loadOccupiedStarts(date, searchEndExclusive);

        DailySlots dailySlots = buildDailySlots(date, occupiedMinutes, now, occupiedStarts, StartGrid.SLOT);
        LocalDateTime nearestAvailableStart = includeNext ? dailySlots.firstAvailableStart() : null;

        if (includeNext && nearestAvailableStart == null) {
            nearestAvailableStart = firstAvailableStart(date.plusDays(1), searchEndExclusive,
                    occupiedMinutes, now, occupiedStarts, StartGrid.SLOT);
        }

        return new AdminAppointmentAvailabilityResponse(offerId, date, BUSINESS_ZONE.getId(),
                StartGrid.SLOT.stepMinutes, closed, dailySlots.slots(), toStartResponse(nearestAvailableStart));
    }

    /**
     * Summarizes one month without searching for the next start.
     * @param offerId selected service
     * @param month current or future salon month within the booking horizon
     * @return daily counts and capacity statuses
     * @throws InvalidAppointmentRequestException for an unsupported month
     * @throws OfferNotFoundException if the service does not exist
     */
    public MonthlyAppointmentAvailabilityResponse monthlyAvailability(long offerId, YearMonth month) {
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
     * @throws InvalidAppointmentRequestException for an unsupported month or search
     * @throws OfferNotFoundException if the service does not exist
     */
    public MonthlyAppointmentAvailabilityResponse monthlyAvailability(
            long offerId, YearMonth month, boolean includeNext) {
        BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        bookingWindow.validateBookingMonth(month);
        LocalDateTime now = bookingWindow.now();
        YearMonth currentMonth = YearMonth.from(now);
        if (month.isBefore(currentMonth)) {
            throw new InvalidAppointmentRequestException("Invalid availability month");
        }
        if (includeNext && !month.equals(currentMonth)) {
            throw new InvalidAppointmentRequestException("Nearest availability requires the current salon month");
        }
        Offer offer = offerQuery.getRequiredOffer(offerId);
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(offer.getDurationMinutes(), offer.getBufferMinutes());
        LocalDate today = now.toLocalDate();
        LocalDate monthEndExclusive = month.atEndOfMonth().plusDays(1);
        LocalDate searchEndExclusive = includeNext ? nearestSearchEndExclusive(today, bookingWindow) : monthEndExclusive;
        LocalDate firstSearchDate = month.equals(currentMonth) ? today : month.atDay(1);
        Set<LocalDateTime> occupiedStarts = loadOccupiedStarts(firstSearchDate, searchEndExclusive);

        var days = new ArrayList<Day>(month.lengthOfMonth());
        LocalDateTime nearestAvailableStart = null;
        for (LocalDate date = month.atDay(1); date.isBefore(monthEndExclusive); date = date.plusDays(1)) {
            if (date.isBefore(today)) {
                days.add(new Day(date, Status.PAST, 0));
                continue;
            }
            List<LocalDateTime> availableStarts = appointmentTimeRules
                    .availableStarts(date, occupiedMinutes, now, occupiedStarts, StartGrid.CUSTOMER)
                    .toList();
            if (includeNext && nearestAvailableStart == null && !availableStarts.isEmpty()) {
                nearestAvailableStart = availableStarts.getFirst();
            }
            Status status = dayStatus(date, availableStarts, occupiedMinutes);
            days.add(new Day(date, status, availableStarts.size()));
        }

        // Only search the remaining days if the current month had no available start.
        if (includeNext && nearestAvailableStart == null) {
            nearestAvailableStart = firstAvailableStart(monthEndExclusive, searchEndExclusive,
                    occupiedMinutes, now, occupiedStarts, StartGrid.CUSTOMER);
        }
        var nextAvailability = includeNext ? new NextAvailability(
                today, searchEndExclusive.minusDays(1), toStartResponse(nearestAvailableStart)) : null;
        return new MonthlyAppointmentAvailabilityResponse(offerId, month.toString(), BUSINESS_ZONE.getId(),
                days, nextAvailability);
    }

    /** Classifies today or a future day using the capacity of chronologically ordered starts. */
    private Status dayStatus(LocalDate date, List<LocalDateTime> availableStarts, int occupiedMinutes) {
        if (availableStarts.isEmpty()) {
            return appointmentTimeRules.isClosed(date) ? Status.CLOSED : Status.FULL;
        }
        int capacity = AppointmentTimeRules.independentCapacity(availableStarts, occupiedMinutes);
        return capacity <= MAX_LIMITED_CAPACITY ? Status.LIMITED : Status.AVAILABLE;
    }

    /** Searches the loaded half-open range in salon time, stopping at the first feasible start. */
    private LocalDateTime firstAvailableStart(
            LocalDate fromInclusive, LocalDate toExclusive, int occupiedMinutes, LocalDateTime now,
            Set<LocalDateTime> occupiedStarts, StartGrid startGrid) {
        return fromInclusive.datesUntil(toExclusive)
                .flatMap(date -> appointmentTimeRules.availableStarts(
                        date, occupiedMinutes, now, occupiedStarts, startGrid))
                .findFirst()
                .orElse(null);
    }

    private static AppointmentStartResponse toStartResponse(LocalDateTime start) {
        return start == null ? null
                : new AppointmentStartResponse(start.toLocalDate(), start.toLocalTime().toString());
    }

    private Set<LocalDateTime> loadOccupiedStarts(LocalDate fromInclusive, LocalDate toExclusive) {
        var range = new AppointmentDateRange(fromInclusive, toExclusive);
        return new HashSet<>(slotRepository.occupiedStartsBetween(
                range.from().atStartOfDay(), range.toExclusive().atStartOfDay()));
    }

    /** Both the 90th day and the last bookable day are eligible starts. */
    private static LocalDate nearestSearchEndExclusive(LocalDate fromInclusive, BookingWindow bookingWindow) {
        LocalDate searchEndExclusive = fromInclusive.plusDays(NEXT_SEARCH_DAYS);
        LocalDate horizonEndExclusive = bookingWindow.lastBookableDate().plusDays(1);
        return searchEndExclusive.isBefore(horizonEndExclusive) ? searchEndExclusive : horizonEndExclusive;
    }

    /**
     * @param slots all daily candidates in chronological order, including unavailable times
     * @param firstAvailableStart earliest feasible start before formatting, or null if none fit
     */
    private record DailySlots(List<AppointmentSlotResponse> slots, LocalDateTime firstAvailableStart) {}

    /** Evaluate each candidate once so a nearest-start search can resume on the following day. */
    private DailySlots buildDailySlots(
            LocalDate date, int occupiedMinutes, LocalDateTime now,
            Set<LocalDateTime> occupiedStarts, StartGrid startGrid) {
        var slots = new ArrayList<AppointmentSlotResponse>();
        LocalDateTime firstAvailableStart = null;
        var candidates = appointmentTimeRules.candidateStarts(date, startGrid).iterator();

        while (candidates.hasNext()) {
            LocalDateTime start = candidates.next();
            boolean available = appointmentTimeRules.isAvailable(
                    start, occupiedMinutes, now, occupiedStarts, startGrid);

            if (available && firstAvailableStart == null) {
                firstAvailableStart = start;
            }

            slots.add(new AppointmentSlotResponse(start.toLocalTime().toString(), available));
        }

        return new DailySlots(List.copyOf(slots), firstAvailableStart);
    }

    /**
     * Finds alternatives using the booked duration and buffer. Only units actually owned
     * by this visit can be reused. Its current start is not an alternative.
     *
     * @param context visit and reference time from {@link AppointmentCalendarService#getReschedulingContext}
     * @param fromInclusive first requested salon date
     * @param toExclusive first excluded day, at most one day past the last bookable date
     * @param includeNext also search from the first day for up to 90 days within the booking horizon
     * @return alternatives on the administrator grid and the optional nearest start
     * @throws InvalidAppointmentRequestException for an invalid range, more than 42 days or a day beyond the horizon
     */
    public AppointmentMoveAvailabilityResponse moveAvailability(
            AppointmentReschedulingContext context, LocalDate fromInclusive, LocalDate toExclusive, boolean includeNext) {
        BookingWindow bookingWindow = AppointmentBookingPolicy.windowAt(context.referenceTime());
        if (fromInclusive != null) {
            bookingWindow.validateBookingDate(fromInclusive);
        }
        var requestedRange = new AppointmentDateRange(fromInclusive, toExclusive);
        requestedRange.validateCalendarLength();
        bookingWindow.validateBookingDate(toExclusive.minusDays(1));
        AppointmentDateRange searchRange = includeNext
                ? new AppointmentDateRange(fromInclusive, nearestSearchEndExclusive(fromInclusive, bookingWindow))
                : requestedRange;
        AppointmentSlotOwner excludedOwner = context.owner();
        Set<LocalDateTime> occupiedStarts = new HashSet<>(slotRepository.occupiedStartsBetweenExcludingOwner(
                searchRange.from().atStartOfDay(), searchRange.toExclusive().atStartOfDay(),
                excludedOwner.orderId(), excludedOwner.guestOrderId()));
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(context.durationMinutes(), context.bufferMinutes());
        var availableStarts = new ArrayList<LocalDateTime>();
        LocalDateTime nearestAvailableStart = null;

        // A nearest-start search may continue beyond the requested range without extending the response list.
        for (LocalDate day = fromInclusive; day.isBefore(searchRange.toExclusive()); day = day.plusDays(1)) {
            List<LocalDateTime> dailyAvailableStarts = appointmentTimeRules
                    .availableStarts(day, occupiedMinutes, bookingWindow.now(), occupiedStarts, StartGrid.SLOT)
                    .filter(start -> !start.equals(context.currentStart()))
                    .toList();
            if (day.isBefore(toExclusive)) {
                availableStarts.addAll(dailyAvailableStarts);
            }
            if (includeNext && nearestAvailableStart == null && !dailyAvailableStarts.isEmpty()) {
                nearestAvailableStart = dailyAvailableStarts.getFirst();
            }
            if (nearestAvailableStart != null && !day.plusDays(1).isBefore(toExclusive)) {
                break;
            }
        }
        return new AppointmentMoveAvailabilityResponse(BUSINESS_ZONE.getId(), StartGrid.SLOT.stepMinutes,
                context.durationMinutes(), context.bufferMinutes(), context.version(),
                availableStarts, nearestAvailableStart);
    }
}
