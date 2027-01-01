package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * Daily availability for a selected service on the customer grid.
 *
 * @param offerId selected service ID
 * @param date requested salon-local day
 * @param timeZone salon time zone ID
 * @param intervalMinutes spacing between candidate starts
 * @param closed whether the salon is closed on that day
 * @param slots chronological candidates, including unavailable starts
 */
@Schema(name = "AppointmentAvailability",
        requiredProperties = {"offerId", "date", "timeZone", "intervalMinutes", "closed", "slots"})
public record AppointmentAvailabilityResponse(
        long offerId, LocalDate date, String timeZone, int intervalMinutes,
        boolean closed, List<AppointmentSlotResponse> slots
) {}
