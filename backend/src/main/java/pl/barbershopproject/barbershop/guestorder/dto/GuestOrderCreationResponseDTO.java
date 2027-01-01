package pl.barbershopproject.barbershop.guestorder.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;

@Schema(description = "Guest order confirmation and payment details",
        requiredProperties = {"guestOrderId", "paymentMethod", "paymentStatus", "checkoutUrl"})
public record GuestOrderCreationResponseDTO(
        @Schema(description = "Unique ID of the created guest order", example = "15")
        Long guestOrderId,

        @Schema(description = "Selected payment method", example = "KARTA_ONLINE")
        PaymentMethod paymentMethod,

        @Schema(description = "Initial payment status", example = "OCZEKUJE_NA_PLATNOSC")
        PaymentStatus paymentStatus,

        @Schema(description = "Stripe Checkout URL, or null when unavailable",
                example = "https://checkout.stripe.com/c/pay/cs_test_abc123", nullable = true)
        String checkoutUrl
) {
}
