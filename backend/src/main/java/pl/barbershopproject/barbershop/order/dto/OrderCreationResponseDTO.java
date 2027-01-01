package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;

@Schema(description = "Order confirmation and payment details",
        requiredProperties = {"orderId", "paymentMethod", "paymentStatus", "checkoutUrl"})
public record OrderCreationResponseDTO(
        @Schema(description = "Unique ID of the created order", example = "10")
        Long orderId,

        @Schema(description = "Selected payment method", example = "KARTA_ONLINE")
        PaymentMethod paymentMethod,

        @Schema(description = "Initial payment status", example = "OCZEKUJE_NA_PLATNOSC")
        PaymentStatus paymentStatus,

        @Schema(description = "Stripe Checkout URL, or null when unavailable",
                example = "https://checkout.stripe.com/c/pay/cs_test_123", nullable = true)
        String checkoutUrl
) {
}
