package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_EXAMPLE;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * Administrator booking for a registered customer or a guest.
 *
 * @param offerId identifier of the service to book
 * @param start requested salon-local start time
 * @param sendConfirmation whether to request email confirmation
 * @param customer account reference or guest contact details
 */
@Schema(name = "AdminAppointmentCreationRequest")
public record AdminAppointmentCreationRequestDTO(
        @Schema(description = "ID of the service to book", example = "3", minimum = "1")
        @NotNull
        @Positive
        Long offerId,
        @Schema(implementation = String.class,
                description = "Requested start in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull
        LocalDateTime start,
        @Schema(description = "Whether to send a confirmation if an email address is available",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        boolean sendConfirmation,
        @NotNull @Valid AdminAppointmentCustomerRequestDTO customer
) {
}
