package pl.barbershopproject.barbershop.auth.otp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Request body used to start passwordless login with a one-time email code.
 */
@Schema(description = "Request payload for requesting a one-time login code via email")
public record EmailLoginCodeRequest(
        @Schema(description = "Email address associated with the account", example = "john.doe@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Email jest wymagany")
        @Email(message = "Niepoprawny format adresu email")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email
) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "EmailLoginCodeRequest[redacted]";
    }
}
