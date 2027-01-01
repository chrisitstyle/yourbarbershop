package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotNull;
import pl.barbershopproject.barbershop.payment.PaymentMethod;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

@Schema(description = "Appointment booking request for a signed-in customer")
public record OrderCreationDTO(
        @Schema(description = "ID of the selected service offer", example = "1")
        @NotNull(message = "ID oferty jest wymagane")
        Long idOffer,

        @Schema(implementation = String.class,
                description = "Scheduled appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-17T10:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull(message = "Data wizyty jest wymagana")
        @Future(message = "Data wizyty musi być w przyszłości")
        LocalDateTime visitDate,

        @Schema(description = "Payment method for this reservation. BLIK uses hosted Stripe Checkout in PLN.", example = "BLIK_ONLINE")
        @NotNull(message = "Metoda płatności jest wymagana")
        PaymentMethod paymentMethod
) {
}