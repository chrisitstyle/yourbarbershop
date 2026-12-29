package pl.barbershopproject.barbershop.appointment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Map;

import static pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.SLOT_UNIT_MINUTES;

/**
 * Recurring salon-local schedule validated when configuration is bound.
 *
 * @param days one opening interval or an explicit closure for every weekday
 */
@Validated
@ConfigurationProperties(prefix = "salon.opening-hours", ignoreUnknownFields = false)
public record SalonOpeningHoursProperties(
        @NotNull @Size(min = 7) Map<DayOfWeek, @NotNull @Valid DayHours> days
) {

    /**
     * Opening hours within a single salon day.
     *
     * @param closed whether the salon is closed all day
     * @param open earliest possible start, absent on closed days
     * @param close latest possible end including the buffer, absent on closed days
     */
    public record DayHours(
            boolean closed,
            @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime open,
            @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime close
    ) {

        /**
         * Validates the configuration of one weekday independently of the current time.
         *
         * @return true for a closure without times or a strictly increasing interval
         *         with both endpoints on five-minute boundaries, without seconds or fractions
         */
        @AssertTrue(message = "Set closed=true without times or provide increasing times on five-minute boundaries")
        public boolean isValidSchedule() {
            if (closed) {
                return open == null && close == null;
            }

            return onFiveMinuteBoundary(open) && onFiveMinuteBoundary(close) && open.isBefore(close);
        }

        private static boolean onFiveMinuteBoundary(LocalTime time) {
            return time != null && time.getMinute() % SLOT_UNIT_MINUTES == 0
                    && time.getSecond() == 0 && time.getNano() == 0;
        }
    }
}
