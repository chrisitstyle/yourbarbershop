package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * Administrator preview on the five-minute grid, including unavailable candidates.
 *
 * @param offerId selected service ID, or null when checking individual units
 * @param date requested salon-local day
 * @param timeZone salon time zone ID
 * @param intervalMinutes spacing between candidate starts
 * @param closed whether the salon is closed on the requested day
 * @param slots chronological candidates with availability flags
 * @param nearest first available start within the search window, or null if absent or not requested
 */
@Schema(name = "AdminAvailability",
        requiredProperties = {"offerId", "date", "timeZone", "intervalMinutes", "closed", "slots", "nearest"})
public record AdminAppointmentAvailabilityResponse(
        @Schema(description = "Selected service ID, or null when checking individual units",
                example = "3", nullable = true)
        Long offerId,
        @Schema(description = "Requested day in Europe/Warsaw", example = "2027-08-17") LocalDate date,
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "Minutes between consecutive starts", example = "5") int intervalMinutes,
        @Schema(description = "Whether the salon is closed on that day", example = "false") boolean closed,
        @Schema(description = "All starts of the day, including unavailable ones")
        List<AppointmentSlotResponse> slots,
        @Schema(description = "First available start, or null if absent or not requested")
        AppointmentStartResponse nearest
) {}
