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
        @Schema(description = "Selected service ID", example = "3") long offerId,
        @Schema(description = "Requested day in Europe/Warsaw", example = "2027-08-17") LocalDate date,
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "Minutes between consecutive starts", example = "15") int intervalMinutes,
        @Schema(description = "Whether the salon is closed on that day", example = "false") boolean closed,
        @Schema(description = "All starts of the day, including unavailable ones") List<AppointmentSlotResponse> slots
) {}
