package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Identifies the Stripe Checkout session to verify for an escalated payment.
 *
 * @param sessionId session identifier starting with {@code cs_}, followed by 1 to 250
 *                  ASCII letters, digits or underscores
 */
@Schema(name = "Session")
public record AdminCheckoutSessionVerificationRequestDTO(
        @Schema(description = "Stripe Checkout Session ID", example = "cs_test_a1b2c3d4e5")
        @NotBlank @Pattern(regexp = "cs_[a-zA-Z0-9_]{1,250}") String sessionId
) {}
