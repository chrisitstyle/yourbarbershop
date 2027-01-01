package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_EXAMPLE;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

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
@Schema(name = "MoveAvailability",
        requiredProperties = {
                "timeZone", "intervalMinutes", "durationMinutes", "bufferMinutes", "version", "starts", "nearest"
        })
public record AppointmentMoveAvailabilityResponse(
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "Minutes between consecutive starts", example = "5") int intervalMinutes,
        @Schema(description = "Booked service duration in minutes", example = "30") int durationMinutes,
        @Schema(description = "Time reserved after the service, in minutes", example = "15") int bufferMinutes,
        @Schema(description = "Order version to send as expectedVersion", example = "0") long version,
        @ArraySchema(schema = @Schema(implementation = String.class,
                description = "Available start in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN))
        List<LocalDateTime> starts,
        @Schema(implementation = String.class,
                description = "First alternative in Europe/Warsaw, without an offset. "
                        + "Null if absent or not requested",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN, nullable = true)
        LocalDateTime nearest
) {}
