package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_EXAMPLE;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * Result stored as JSON for idempotent replay, even after subsequent moves.
 * All times are local to the salon.
 *
 * @param id order source and identifier, separated by a colon
 * @param previousStart appointment start immediately before this move
 * @param start new appointment start
 * @param end end of the service, excluding the buffer
 * @param blockedUntil end of the reserved time, including the buffer
 * @param version order version immediately after this move
 */
@Schema(name = "Result",
        requiredProperties = {"id", "previousStart", "start", "end", "blockedUntil", "version"})
public record AdminReschedulingResponse(
        @Schema(description = "Order type and ID, separated by a colon", example = "order:42")
        String id,
        @Schema(implementation = String.class,
                description = "Start before this move in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime previousStart,
        @Schema(implementation = String.class,
                description = "New start in Europe/Warsaw, without an offset",
                example = "2027-08-18T10:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime start,
        @Schema(implementation = String.class,
                description = "End of service in Europe/Warsaw, without an offset",
                example = "2027-08-18T10:30:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime end,
        @Schema(implementation = String.class,
                description = "End of the reserved time in Europe/Warsaw, without an offset",
                example = "2027-08-18T10:45:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime blockedUntil,
        @Schema(description = "Order version after this move", example = "1") long version
) {}
