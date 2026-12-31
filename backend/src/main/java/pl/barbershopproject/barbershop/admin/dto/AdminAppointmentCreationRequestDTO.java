package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDateTime;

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
        @NotNull @Positive Long offerId,
        @NotNull LocalDateTime start,
        boolean sendConfirmation,
        @NotNull @Valid AdminAppointmentCustomerRequestDTO customer
) {
}
