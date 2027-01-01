package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

/**
 * Administrator calendar for a half-open date range.
 *
 * @param timeZone salon time zone ID
 * @param openingHours recurring salon hours by weekday
 * @param appointments visits overlapping the range, ordered by start and calendar ID
 */
@Schema(requiredProperties = {"timeZone", "openingHours", "appointments"})
public record AppointmentCalendarResponse(
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "Opening hours by day of the week", example = """
                {"MONDAY":{"open":"09:00","close":"20:00"},"SUNDAY":{"closed":true}}""")
        Map<DayOfWeek, AppointmentCalendarOpeningHoursResponse> openingHours,
        List<AppointmentCalendarVisitResponse> appointments
) {}
