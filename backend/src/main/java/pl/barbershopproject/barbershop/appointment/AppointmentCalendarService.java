package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static pl.barbershopproject.barbershop.appointment.AppointmentCalendarResponse.OpeningHours;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@Service
@RequiredArgsConstructor
public class AppointmentCalendarService {
    private final AppointmentCalendarQuery calendarQuery;
    private final SalonOpeningHoursService openingHours;

    /**
     * Reads existing appointments independently of the booking horizon.
     * @param from first included day
     * @param to first excluded day
     * @return the calendar and salon schedule
     * @throws IllegalArgumentException for an unsupported database range or more than 42 days
     */
    @Transactional(readOnly = true)
    public AppointmentCalendarResponse read(LocalDate from, LocalDate to) {
        new AppointmentDateRange(from, to).validateOverlapQuery();
        return new AppointmentCalendarResponse(BUSINESS_ZONE.getId(), schedule(from),
                calendarQuery.findOverlapping(from.atStartOfDay(), to.atStartOfDay()));
    }

    public record SearchResponse(String timeZone, Map<DayOfWeek, OpeningHours> openingHours,
                                 List<AppointmentCalendarResponse.Visit> appointments, List<String> serviceNames) {}

    /**
     * @param request filters and the same half-open range as {@link #read}, including legacy visits
     * @return matching visits and the service names for the range
     * @throws IllegalArgumentException for invalid filters or an unsupported calendar range
     */
    @Transactional(readOnly = true)
    public SearchResponse search(AppointmentCalendarSearchRequest request) {
        new AppointmentDateRange(request.from(), request.to()).validateOverlapQuery();
        request.validateFilters();
        var from = request.from().atStartOfDay();
        var to = request.to().atStartOfDay();
        return new SearchResponse(BUSINESS_ZONE.getId(), schedule(request.from()),
                calendarQuery.findOverlapping(from, to, request),
                calendarQuery.serviceNames(from, to, request.includeCancelled()));
    }

    /**
     * Loads a registered or guest order independently of the booking horizon.
     * @param type calendar source (order or guest-order)
     * @param id positive order key in that source
     * @return the visit and its rescheduling eligibility
     * @throws IllegalArgumentException for an invalid source or key
     * @throws NoSuchElementException if the appointment does not exist
     */
    @Transactional(readOnly = true)
    public AppointmentCalendarDetailsResponse details(String type, long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Invalid appointment identifier");
        }
        return calendarQuery.details(type, id)
                .orElseThrow(() -> new NoSuchElementException("Appointment not found"));
    }

    /**
     * Uses the eligibility decision and booked service from a single calendar lookup.
     * @param type calendar source (order or guest-order)
     * @param id positive order key in that source
     * @return the verified owner and timing needed to preview a move
     * @throws IllegalArgumentException for an invalid source or key
     * @throws NoSuchElementException if the appointment does not exist
     * @throws ReschedulingPolicy.Conflict if the visit cannot be moved
     */
    @Transactional(readOnly = true)
    public AppointmentReschedulingContext reschedulingContext(String type, long id) {
        AppointmentCalendarDetailsResponse visit = details(type, id);
        if (!visit.canReschedule()) {
            throw new ReschedulingPolicy.Conflict(visit.restriction());
        }
        // The calendar key identifies the order, not the customer's account.
        String calendarId = visit.id();
        long orderId = Long.parseLong(calendarId.substring(calendarId.indexOf(':') + 1));
        AppointmentSlotOwner owner = switch (visit.customerType()) {
            case REGISTERED -> new AppointmentSlotOwner(orderId, null);
            case GUEST -> new AppointmentSlotOwner(null, orderId);
        };
        return new AppointmentReschedulingContext(owner, visit.start(), visit.durationMinutes(),
                visit.bufferMinutes(), visit.version());
    }

    private Map<DayOfWeek, OpeningHours> schedule(LocalDate from) {
        var schedule = new EnumMap<DayOfWeek, OpeningHours>(DayOfWeek.class);
        // The first seven dates cover the recurring schedule, even for a shorter request.
        for (int offset = 0; offset < DayOfWeek.values().length; offset++) {
            LocalDate date = from.plusDays(offset);
            var hours = openingHours.hoursFor(date);
            schedule.put(date.getDayOfWeek(), new OpeningHours(hours.closed() ? Boolean.TRUE : null,
                    hours.open(), hours.close()));
        }
        return schedule;
    }
}
