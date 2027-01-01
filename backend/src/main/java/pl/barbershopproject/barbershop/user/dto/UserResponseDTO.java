package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.user.Role;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

@Schema(description = "Response payload after creating or updating a user",
        requiredProperties = {"idUser", "firstname", "lastname", "email", "role"})
public record UserResponseDTO(
        @Schema(description = "Unique identifier of the newly created user", example = "2")
        Long idUser,

        @Schema(description = "User's first name", example = "Jan")
        String firstname,

        @Schema(description = "User's last name", example = "Kowalski")
        String lastname,

        @Schema(description = "User's email address", example = "jan.kowalski@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        String email,

        @Schema(description = "Role assigned to the user", example = "USER")
        Role role
) {}
