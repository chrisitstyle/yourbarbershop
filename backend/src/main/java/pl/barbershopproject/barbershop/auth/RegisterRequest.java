package pl.barbershopproject.barbershop.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;
import pl.barbershopproject.barbershop.validation.NewPassword;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.MIN_PASSWORD_LENGTH;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.PASSWORD_BYTE_LIMIT_DESCRIPTION;

@Schema(description = "Request payload for registering a new user account with CAPTCHA verification")
public record RegisterRequest(
        @Schema(description = "User's first name", example = "John")
        @NotBlank(message = "Imię jest wymagane")
        String firstname,

        @Schema(description = "User's last name", example = "Doe")
        @NotBlank(message = "Nazwisko jest wymagane")
        String lastname,

        @Schema(description = "User's email address", example = "john.doe@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Email jest wymagany")
        @Email(message = "Nieprawidłowy format adresu email")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email,

        @Schema(description = "Account password. " + PASSWORD_BYTE_LIMIT_DESCRIPTION,
                example = "Secret password 123", minLength = MIN_PASSWORD_LENGTH,
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NewPassword
        String password,

        @Schema(description = "Google reCAPTCHA token verified on the server", example = "03AFcWeA7...")
        @NotBlank(message = "CAPTCHA jest wymagana")
        String captchaToken
) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
