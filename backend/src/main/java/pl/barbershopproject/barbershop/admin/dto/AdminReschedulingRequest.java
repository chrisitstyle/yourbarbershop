package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.LocalDateTime;

/**
 * Administrator's request to move an existing appointment.
 *
 * @param newStart proposed salon-local start
 * @param expectedVersion order version observed before the move
 * @param sendNotification whether to notify the customer if an email address is available
 */
@Schema(name = "Request")
public record AdminReschedulingRequest(
        @NotNull LocalDateTime newStart,
        @NotNull @PositiveOrZero Long expectedVersion,
        boolean sendNotification
) {}
