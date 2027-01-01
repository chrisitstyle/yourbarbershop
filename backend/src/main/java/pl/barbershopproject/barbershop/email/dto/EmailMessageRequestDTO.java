package pl.barbershopproject.barbershop.email.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.CodePointLength;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Plain-text message submitted by an administrator. Lengths count Unicode code points.
 *
 * @param to single recipient address without header controls or list separators
 * @param subject single-line subject without CR, LF or NUL
 * @param message plain-text body that may span multiple lines
 */
@Schema(name = "EmailMessage", description = "Payload for sending custom email notifications")
public record EmailMessageRequestDTO(
        @Schema(description = "Single recipient email address", example = "client@example.com",
                format = "email", maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Adres e-mail odbiorcy jest wymagany")
        @Email(regexp = "[^,;\\r\\n\\x00]*", message = "Podaj jeden prawidłowy adres e-mail")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String to,

        @Schema(description = "Single-line email subject", example = "Appointment Reminder",
                maxLength = EmailMessageRequestDTO.MAX_SUBJECT_LENGTH)
        @NotBlank(message = "Temat wiadomości jest wymagany")
        @Pattern(regexp = "[^\\r\\n\\x00]*", message = "Temat zawiera niedozwolone znaki")
        @CodePointLength(max = EmailMessageRequestDTO.MAX_SUBJECT_LENGTH,
                message = "Temat może mieć maksymalnie {max} znaków")
        String subject,

        @Schema(description = "Multiline plain-text body", example = "Your appointment is scheduled for tomorrow at 10:00 AM.",
                maxLength = EmailMessageRequestDTO.MAX_MESSAGE_LENGTH)
        @NotBlank(message = "Treść wiadomości jest wymagana")
        @CodePointLength(max = EmailMessageRequestDTO.MAX_MESSAGE_LENGTH,
                message = "Treść wiadomości może mieć maksymalnie {max} znaków")
        String message
) {
    private static final int MAX_SUBJECT_LENGTH = 120;
    private static final int MAX_MESSAGE_LENGTH = 1200;

    @Override
    public String toString() {
        return "EmailMessageRequestDTO[redacted]";
    }
}
