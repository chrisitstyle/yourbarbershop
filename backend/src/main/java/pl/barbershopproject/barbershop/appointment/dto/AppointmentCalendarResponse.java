package pl.barbershopproject.barbershop.appointment.dto;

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
public record AppointmentCalendarResponse(
        String timeZone,
        Map<DayOfWeek, AppointmentCalendarOpeningHoursResponse> openingHours,
        List<AppointmentCalendarVisitResponse> appointments
) {}
