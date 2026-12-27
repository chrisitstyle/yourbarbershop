package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;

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
        long days = ChronoUnit.DAYS.between(from, to);
        if (days < 1 || days > MAX_RANGE_DAYS || from.isBefore(MIN_DATE) || to.isAfter(MAX_DATE)) {
            throw new IllegalArgumentException("Expected a supported calendar range of 1 to 42 days");
        }

        var schedule = new EnumMap<DayOfWeek, OpeningHours>(DayOfWeek.class);
        // The first seven dates cover the recurring schedule, even for a shorter request.
        for (int offset = 0; offset < DayOfWeek.values().length; offset++) {
            LocalDate date = from.plusDays(offset);
            var hours = openingHours.hoursFor(date);
            schedule.put(date.getDayOfWeek(), new OpeningHours(hours.closed() ? Boolean.TRUE : null,
                    hours.open(), hours.close()));
        }
        return new AppointmentCalendarResponse(BUSINESS_ZONE.getId(), schedule,
                calendarQuery.findOverlapping(from.atStartOfDay(), to.atStartOfDay()));
    }
}
