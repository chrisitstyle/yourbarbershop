package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static pl.barbershopproject.barbershop.appointment.AppointmentCalendarResponse.OpeningHours;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@Service
@RequiredArgsConstructor
public class AppointmentCalendarService {
    private static final int MAX_RANGE_DAYS = 42;
    private static final LocalDate MIN_DATE = LocalDate.of(1000, 1, 2);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);

    private final AppointmentCalendarQuery calendarQuery;
    private final SalonOpeningHoursService openingHours;

    @Transactional(readOnly = true)
    public AppointmentCalendarResponse read(LocalDate from, LocalDate to) {
        validateRange(from, to);
        return new AppointmentCalendarResponse(BUSINESS_ZONE.getId(), schedule(from),
                calendarQuery.findOverlapping(from.atStartOfDay(), to.atStartOfDay()));
    }

    public record SearchResponse(String timeZone, Map<DayOfWeek, OpeningHours> openingHours,
                                 List<AppointmentCalendarResponse.Visit> appointments, List<String> serviceNames) {}

    @Transactional(readOnly = true)
    public SearchResponse search(AppointmentCalendarSearchRequest request) {
        validateRange(request.from(), request.to());
        request.validateFilters();
        var from = request.from().atStartOfDay();
        var to = request.to().atStartOfDay();
        return new SearchResponse(BUSINESS_ZONE.getId(), schedule(request.from()),
                calendarQuery.findOverlapping(from, to, request),
                calendarQuery.serviceNames(from, to, request.includeCancelled()));
    }

    @Transactional(readOnly = true)
    public AppointmentCalendarDetailsResponse details(String type, long id) {
        if (id <= 0) throw new IllegalArgumentException("Invalid appointment identifier");
        return calendarQuery.details(type, id)
                .orElseThrow(() -> new NoSuchElementException("Appointment not found"));
    }

    private static void validateRange(LocalDate from, LocalDate to) {
        long days = ChronoUnit.DAYS.between(from, to);
        if (days < 1 || days > MAX_RANGE_DAYS || from.isBefore(MIN_DATE) || to.isAfter(MAX_DATE)) {
            throw new IllegalArgumentException("Expected a supported calendar range of 1 to 42 days");
        }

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
