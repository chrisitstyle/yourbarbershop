package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Alternative starts for the booked service, excluding the current appointment start.
 *
 * @param timeZone salon time zone ID
 * @param intervalMinutes spacing between candidate starts
 * @param durationMinutes historical service duration, excluding the buffer
 * @param bufferMinutes additional time blocked after the service
 * @param version order version observed by the preview
 * @param starts chronological salon-local alternatives in the requested half-open range
 * @param nearest first alternative in the search window, or null if absent or not requested
 */
@Schema(name = "MoveAvailability")
public record AppointmentMoveAvailabilityResponse(
        String timeZone, int intervalMinutes, int durationMinutes, int bufferMinutes,
        long version, List<LocalDateTime> starts, LocalDateTime nearest
) {}
