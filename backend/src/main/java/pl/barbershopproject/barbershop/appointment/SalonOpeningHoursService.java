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

    public DayHours hoursFor(LocalDate date) {
        return properties.days().get(date.getDayOfWeek());
    }

    /** Checks a non-empty interval including any buffer. The end may equal closing time. */
    public boolean isWithinOpeningHours(LocalDateTime start, LocalDateTime end) {
        LocalDate date = start.toLocalDate();
        DayHours hours = hoursFor(date);
        return !hours.closed() && start.isBefore(end)
                && !start.isBefore(date.atTime(hours.open()))
                && !end.isAfter(date.atTime(hours.close()));
    }
}
