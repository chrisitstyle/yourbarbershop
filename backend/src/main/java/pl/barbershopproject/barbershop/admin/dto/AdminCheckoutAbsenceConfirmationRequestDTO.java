package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Supplies evidence that Stripe Support confirmed the absence of a payable session or charge.
 *
 * @param stripeSupportCase nonblank support case reference of at most 160 characters
 */
@Schema(name = "AbsenceEvidence")
public record AdminCheckoutAbsenceConfirmationRequestDTO(
        @Schema(description = "Nonblank support case reference", example = "sco_123456789", pattern = ".*\\S.*")
        @NotBlank @Size(max = 160) String stripeSupportCase
) {}
