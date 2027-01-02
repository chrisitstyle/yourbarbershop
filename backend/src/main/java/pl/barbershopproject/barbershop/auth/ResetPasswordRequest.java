package pl.barbershopproject.barbershop.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import pl.barbershopproject.barbershop.validation.NewPassword;

import static pl.barbershopproject.barbershop.validation.PasswordConstraints.MIN_PASSWORD_LENGTH;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.PASSWORD_BYTE_LIMIT_DESCRIPTION;

@Data
@Schema(description = "Request payload for setting a new password using a reset token")
public class ResetPasswordRequest {

    @Schema(description = "One-time password reset token received via email", example = "a1b2c3d4-e5f6-7890-abcd-1234567890ab")
    @NotBlank(message = "Token nie może być pusty")
    private String token;

    @Schema(description = "New password to set for the account. " + PASSWORD_BYTE_LIMIT_DESCRIPTION,
            example = "New secret password 123", minLength = MIN_PASSWORD_LENGTH,
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NewPassword
    private String newPassword;

    @Schema(description = "Confirmation of the new password", example = "New secret password 123")
    @NotBlank(message = "Potwierdzenie hasła nie może być puste")
    private String confirmPassword;

    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "ResetPasswordRequest[redacted]";
    }
}
