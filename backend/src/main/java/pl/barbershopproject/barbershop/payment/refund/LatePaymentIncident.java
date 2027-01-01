package pl.barbershopproject.barbershop.payment.refund;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;

@Schema(requiredProperties = {
        "incidentId", "paymentId", "reservationId", "reservationType", "paymentMethod", "amount", "currency",
        "paymentIntentId", "detectedAt", "paymentStatus", "reservationStatus", "refundId", "refundStatus",
        "stripeRefundId", "reviewReason", "handlingStatus", "unavailableReason", "refundAvailable",
        "recheckAvailable"
})
public record LatePaymentIncident(
        @Schema(example = "12") long incidentId,
        @Schema(example = "47", nullable = true) Long paymentId,
        @Schema(description = "Order ID within its type", example = "18") String reservationId,
        @Schema(allowableValues = {"ORDER", "GUEST_ORDER"}, example = "ORDER") EntityType reservationType,
        @Schema(example = "KARTA_ONLINE", nullable = true) PaymentMethod paymentMethod,
        @Schema(example = "80.00", nullable = true) BigDecimal amount,
        @Schema(example = "PLN", nullable = true) String currency,
        @Schema(example = "pi_123456789", nullable = true) String paymentIntentId,
        @Schema(example = "2027-08-10T10:30:00Z") Instant detectedAt,
        @Schema(example = "WYGASLA", nullable = true) PaymentStatus paymentStatus,
        @Schema(example = "ANULOWANE", nullable = true) OrderStatus reservationStatus,
        @Schema(description = "Null until a refund is requested", example = "9", nullable = true) Long refundId,
        @Schema(description = "Null until a refund is requested", example = "FAILED", nullable = true)
        RefundStatus refundStatus,
        @Schema(description = "Null until Stripe assigns an ID", example = "re_123456789", nullable = true)
        String stripeRefundId,
        @JsonIgnore boolean eligible,
        @Schema(description = "Null when no review is required", example = "lost_or_stolen_card", nullable = true)
        String reviewReason,
        @Schema(example = "NEEDS_REVIEW") HandlingStatus handlingStatus
) {

    public enum HandlingStatus { AWAITING_DECISION, INITIATED, PROCESSING, RESOLVED, NEEDS_REVIEW }

    @Schema(description = "Whether a refund can be requested now", example = "false")
    public boolean isRefundAvailable() {
        return handlingStatus == HandlingStatus.AWAITING_DECISION;
    }

    @Schema(description = "Whether the refund request can be repeated to check its outcome", example = "false")
    public boolean isRecheckAvailable() {
        return eligible && (refundStatus == null && reviewReason != null || refundStatus == RefundStatus.REQUESTED
                || refundStatus == RefundStatus.SUBMITTING || refundStatus == RefundStatus.RECONCILIATION_REQUIRED);
    }

    @Schema(description = "Reason why a refund cannot be requested, or null",
            example = "lost_or_stolen_card", nullable = true)
    public String getUnavailableReason() {
        if (reviewReason != null) return reviewReason;
        if (refundStatus != null) return "REFUND_" + refundStatus.name();
        return eligible ? null : "CAPTURE_OR_RESERVATION_MISMATCH";
    }
}
