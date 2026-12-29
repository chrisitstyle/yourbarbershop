package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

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
@Schema(name = "Result")
public record AdminReschedulingResponse(
        String id,
        LocalDateTime previousStart,
        LocalDateTime start,
        LocalDateTime end,
        LocalDateTime blockedUntil,
        long version
) {}
