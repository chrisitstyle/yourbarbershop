package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;
import pl.barbershopproject.barbershop.validation.NewPassword;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.MIN_PASSWORD_LENGTH;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.PASSWORD_BYTE_LIMIT_DESCRIPTION;

/** Administrative account creation. Email format validation applies only to incoming requests. */
@Schema(description = "User account creation request for administrators")
public record UserCreationDTO(
        @Schema(description = "User's first name", example = "John")
        @NotBlank String firstname,

        @Schema(description = "User's last name", example = "Doe")
        @NotBlank String lastname,

        @Schema(description = "User's email address", example = "john.doe@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank
        @Email(message = "Niepoprawny format adresu email")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email,

        @Schema(description = "Account password. " + PASSWORD_BYTE_LIMIT_DESCRIPTION,
                example = "Secret password 123", minLength = MIN_PASSWORD_LENGTH,
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NewPassword
        String password,

        @Schema(description = "Assigned user role", example = "USER", allowableValues = {"USER", "ADMIN"})
        @NotBlank String role
) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "UserCreationDTO[redacted]";
    }
}
