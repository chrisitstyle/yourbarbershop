package pl.barbershopproject.barbershop.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.Instant;

@Schema(requiredProperties = {"holdUntil", "serverTime", "paymentStatus", "orderStatus", "underReview"})
public record PaymentLinkStatusDTO(
        @Schema(description = "Payment deadline, or null when no hold is recorded",
                example = "2027-08-10T10:15:00Z", nullable = true)
        Instant holdUntil,
        @Schema(example = "2027-08-10T10:00:00Z") Instant serverTime,
        @Schema(example = "OCZEKUJE_NA_PLATNOSC") PaymentStatus paymentStatus,
        @Schema(example = "NOWE") OrderStatus orderStatus,
        @Schema(description = "Whether the payment outcome is being verified", example = "false")
        boolean underReview
) {
}
