package pl.barbershopproject.barbershop.guestorder.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_FIRST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_LAST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_PHONE_NUMBER_LENGTH;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Edits a guest booking without removing a previously supplied email address.
 *
 * @param firstname guest's given name
 * @param lastname guest's family name
 * @param phonenumber guest's contact number
 * @param email optional only when the booking has no email
 * @param idOffer replacement service, or null to keep the booked service
 * @param visitDate salon-local appointment start
 * @param orderStatus requested status, or null to retain the current status
 * @param expectedVersion version used for optimistic concurrency control
 */
@Schema(description = "Guest order update by an administrator")
public record GuestOrderUpdateRequestDTO(
        @Schema(description = "Updated guest first name", example = "Jan",
                maxLength = MAX_FIRST_NAME_LENGTH)
        @NotBlank(message = "Imię jest wymagane")
        @CodePointLength(max = MAX_FIRST_NAME_LENGTH, message = "Imię może zawierać maksymalnie {max} znaków")
        String firstname,

        @Schema(description = "Updated guest last name", example = "Kowalski",
                maxLength = MAX_LAST_NAME_LENGTH)
        @NotBlank(message = "Nazwisko jest wymagane")
        @CodePointLength(max = MAX_LAST_NAME_LENGTH, message = "Nazwisko może zawierać maksymalnie {max} znaków")
        String lastname,

        @Schema(description = "Updated phone number", example = "+48987654321",
                maxLength = MAX_PHONE_NUMBER_LENGTH)
        @NotBlank(message = "Numer telefonu jest wymagany")
        @CodePointLength(max = MAX_PHONE_NUMBER_LENGTH, message = "Numer telefonu może zawierać maksymalnie {max} znaków")
        String phonenumber,

        @Schema(description = "Updated email address", example = "jan.kowalski@example.com",
                maxLength = MAX_EMAIL_LENGTH, types = {"string", "null"})
        @Email(message = "Adres email ma nieprawidłowy format")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email,

        @Schema(description = "ID of the selected offer. Required while the order has a catalogue offer. "
                + "Null or omitted only if that offer was deleted",
                example = "1", nullable = true)
        Long idOffer,

        @Schema(implementation = String.class,
                description = "New appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-17T15:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull(message = "Data wizyty jest wymagana")
        LocalDateTime visitDate,

        @Schema(description = "Updated order status. Null or omitted keeps the current value",
                example = "ZREALIZOWANE", nullable = true)
        OrderStatus orderStatus,

        @Schema(description = "Version of the order read before the change. An outdated version returns 409",
                example = "0")
        @NotNull Long expectedVersion
) {
}
