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
        String timeZone,
        Map<DayOfWeek, AppointmentCalendarOpeningHoursResponse> openingHours,
        List<AppointmentCalendarVisitResponse> appointments,
        List<String> serviceNames
) {}
