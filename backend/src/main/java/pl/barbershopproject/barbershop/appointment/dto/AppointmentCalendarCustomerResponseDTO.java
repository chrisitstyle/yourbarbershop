package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Contact data for the appointment details view only. Missing values are returned as null.
 *
 * @param firstName customer's given name
 * @param lastName customer's surname
 * @param phone guest phone number, always null for registered customers
 * @param email contact email address
 */
@Schema(name = "AppointmentCalendarCustomerResponse",
        description = "Contact details available for the appointment. Missing values are null",
        requiredProperties = {"firstName", "lastName", "phone", "email"})
public record AppointmentCalendarCustomerResponseDTO(
        @Schema(description = "Given name, or null when unavailable", example = "Jan", nullable = true)
        String firstName,

        @Schema(description = "Surname, or null when unavailable", example = "Kowalski", nullable = true)
        String lastName,

        @Schema(description = "Guest phone number. Null for registered customers",
                example = "+48 500 600 700", nullable = true)
        String phone,

        @Schema(description = "Contact email address, or null when unavailable",
                example = "jan.kowalski@example.com", maxLength = MAX_EMAIL_LENGTH, nullable = true)
        String email
) {
}
