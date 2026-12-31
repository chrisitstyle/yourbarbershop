package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

@Schema(description = "Request payload for updating user personal information")
public record UserProfileUpdateRequestDTO(
        @Schema(description = "Updated first name", example = "John")
        @NotBlank(message = "Firstname jest wymagane")
        String firstname,

        @Schema(description = "Updated last name", example = "Doe")
        @NotBlank(message = "Lastname jest wymagane")
        String lastname,

        @Schema(description = "Updated email address", example = "john.doe.updated@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Email jest wymagany")
        @Email(message = "Email powinien byc poprawny")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email
) {
}
