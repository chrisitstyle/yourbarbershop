package pl.barbershopproject.barbershop.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.Instant;

@Schema(requiredProperties = {"holdUntil", "serverTime", "paymentStatus", "orderStatus", "underReview"})
public record PaymentLinkStatusDTO(
        @Schema(description = "Payment deadline, or null when no hold is recorded", nullable = true)
        Instant holdUntil,
        Instant serverTime,
        PaymentStatus paymentStatus,
        OrderStatus orderStatus,
        boolean underReview
) {
}
