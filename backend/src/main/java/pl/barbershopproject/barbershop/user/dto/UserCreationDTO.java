package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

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

        @Schema(description = "Account password", example = "test1234")
        @NotBlank String password,

        @Schema(description = "Assigned user role", example = "USER", allowableValues = {"USER", "ADMIN"})
        @NotBlank String role
) {
}
