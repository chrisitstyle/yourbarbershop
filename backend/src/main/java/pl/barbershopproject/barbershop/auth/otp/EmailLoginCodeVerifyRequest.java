package pl.barbershopproject.barbershop.auth.otp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.CodePointLength;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

@Schema(description = "Request payload for verifying a received email OTP login code")
public record EmailLoginCodeVerifyRequest(
        @Schema(description = "User's email address", example = "john.doe@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Email jest wymagany")
        @Email(message = "Niepoprawny format adresu email")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email,

        @Schema(description = "One-time 6-digit login code", example = "123456")
        @NotBlank(message = "Kod jest wymagany")
        @Pattern(regexp = "\\d{6}", message = "Code must contain 6 digits")
        String code
) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "EmailLoginCodeVerifyRequest[redacted]";
    }
}
