package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

/**
 * Filtered administrator calendar with the service names available for filtering.
 *
 * @param timeZone salon time zone ID
 * @param openingHours recurring salon hours by weekday
 * @param appointments matching visits ordered by start and calendar ID
 * @param serviceNames distinct booked names for the range and cancellation setting, before other filters
 */
@Schema(name = "SearchResponse",
        requiredProperties = {"timeZone", "openingHours", "appointments", "serviceNames"})
public record AppointmentCalendarSearchResponse(
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "Opening hours by day of the week", example = """
                {"MONDAY":{"open":"09:00","close":"20:00"},"SUNDAY":{"closed":true}}""")
        Map<DayOfWeek, AppointmentCalendarOpeningHoursResponse> openingHours,
        List<AppointmentCalendarVisitResponse> appointments,
        @Schema(description = "Service names booked in the range, regardless of the other filters",
                example = "[\"Strzyżenie\",\"Strzyżenie brody\"]")
        List<String> serviceNames
) {}
