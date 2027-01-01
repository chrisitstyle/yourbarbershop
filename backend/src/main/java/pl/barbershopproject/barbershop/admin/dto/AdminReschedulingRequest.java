package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_EXAMPLE;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * Administrator's request to move an existing appointment.
 *
 * @param newStart proposed salon-local start
 * @param expectedVersion order version observed before the move
 * @param sendNotification whether to notify the customer if an email address is available
 */
@Schema(name = "Request")
public record AdminReschedulingRequest(
        @Schema(implementation = String.class,
                description = "Proposed start in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull
        LocalDateTime newStart,
        @Schema(minimum = "0")
        @NotNull
        @PositiveOrZero
        Long expectedVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean sendNotification
) {}
