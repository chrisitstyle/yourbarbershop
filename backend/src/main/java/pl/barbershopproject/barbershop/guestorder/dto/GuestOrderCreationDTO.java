package pl.barbershopproject.barbershop.guestorder.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;
import pl.barbershopproject.barbershop.payment.PaymentMethod;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_FIRST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_LAST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_PHONE_NUMBER_LENGTH;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.EMAIL_TOO_LONG_MESSAGE;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Creates a public guest booking with required contact details.
 *
 * @param firstname guest's given name
 * @param lastname guest's family name
 * @param phonenumber guest's contact number
 * @param email required guest email address
 * @param idOffer selected service
 * @param visitDate salon-local appointment start
 * @param paymentMethod selected payment method
 */
@Schema(description = "Guest appointment booking request")
public record GuestOrderCreationDTO(
        @Schema(description = "Guest's first name", example = "Jan",
                maxLength = MAX_FIRST_NAME_LENGTH)
        @NotBlank(message = "Imię jest wymagane")
        @CodePointLength(max = MAX_FIRST_NAME_LENGTH, message = "Imię może zawierać maksymalnie {max} znaków")
        String firstname,

        @Schema(description = "Guest's last name", example = "Kowalski",
                maxLength = MAX_LAST_NAME_LENGTH)
        @NotBlank(message = "Nazwisko jest wymagane")
        @CodePointLength(max = MAX_LAST_NAME_LENGTH, message = "Nazwisko może zawierać maksymalnie {max} znaków")
        String lastname,

        @Schema(description = "Guest's phone number", example = "+48123456789",
                maxLength = MAX_PHONE_NUMBER_LENGTH)
        @NotBlank(message = "Numer telefonu jest wymagany")
        @CodePointLength(max = MAX_PHONE_NUMBER_LENGTH, message = "Numer telefonu może zawierać maksymalnie {max} znaków")
        String phonenumber,

        @Schema(description = "Guest's email address", example = "jan.kowalski@example.com",
                maxLength = MAX_EMAIL_LENGTH)
        @NotBlank(message = "Adres email jest wymagany")
        @Email(message = "Niepoprawny format adresu email")
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = EMAIL_TOO_LONG_MESSAGE)
        String email,

        @Schema(description = "ID of the selected service offer", example = "1")
        @NotNull(message = "ID oferty jest wymagane")
        Long idOffer,

        @Schema(implementation = String.class,
                description = "Scheduled appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-17T14:30:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull(message = "Data wizyty jest wymagana")
        @Future(message = "Data wizyty musi być w przyszłości")
        LocalDateTime visitDate,

        @Schema(description = "Payment method for this reservation. BLIK uses hosted Stripe Checkout in PLN.", example = "BLIK_ONLINE")
        @NotNull(message = "Metoda płatności jest wymagana")
        PaymentMethod paymentMethod
) {
}
