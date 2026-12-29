package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.appointment.SalonOpeningHoursProperties.DayHours;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Evaluates the weekly schedule using salon-local dates and times in Europe/Warsaw. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(SalonOpeningHoursProperties.class)
public class SalonOpeningHoursService {

    private final SalonOpeningHoursProperties properties;

    /**
     * Looks up the weekly schedule without applying the booking horizon.
     *
     * @param date calendar date in the salon time zone
     * @return the recurring hours for its weekday, including an explicit closure
     */
    public DayHours hoursFor(LocalDate date) {
        return properties.days().get(date.getDayOfWeek());
    }

    /**
     * Checks only the opening interval, independently of grid alignment and occupancy.
     *
     * @param start salon-local visit start
     * @param end end of service including any buffer
     * @return true for a non-empty interval contained in one open day, including an end at closing
     */
    public boolean isWithinOpeningHours(LocalDateTime start, LocalDateTime end) {
        LocalDate date = start.toLocalDate();
        DayHours openingHours = hoursFor(date);

        return !openingHours.closed() && start.isBefore(end)
                && !start.isBefore(date.atTime(openingHours.open()))
                && !end.isAfter(date.atTime(openingHours.close()));
    }
}
