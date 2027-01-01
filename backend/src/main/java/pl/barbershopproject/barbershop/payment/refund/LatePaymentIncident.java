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
        long incidentId,
        @Schema(nullable = true) Long paymentId,
        String reservationId,
        @Schema(allowableValues = {"ORDER", "GUEST_ORDER"}) EntityType reservationType,
        @Schema(nullable = true) PaymentMethod paymentMethod,
        @Schema(nullable = true) BigDecimal amount,
        @Schema(nullable = true) String currency,
        @Schema(nullable = true) String paymentIntentId,
        Instant detectedAt,
        @Schema(nullable = true) PaymentStatus paymentStatus,
        @Schema(nullable = true) OrderStatus reservationStatus,
        @Schema(nullable = true) Long refundId,
        @Schema(nullable = true) RefundStatus refundStatus,
        @Schema(nullable = true) String stripeRefundId,
        @JsonIgnore boolean eligible,
        @Schema(nullable = true) String reviewReason,
        HandlingStatus handlingStatus
) {

    public enum HandlingStatus { AWAITING_DECISION, INITIATED, PROCESSING, RESOLVED, NEEDS_REVIEW }

    public boolean isRefundAvailable() {
        return handlingStatus == HandlingStatus.AWAITING_DECISION;
    }

    public boolean isRecheckAvailable() {
        return eligible && (refundStatus == null && reviewReason != null || refundStatus == RefundStatus.REQUESTED
                || refundStatus == RefundStatus.SUBMITTING || refundStatus == RefundStatus.RECONCILIATION_REQUIRED);
    }

    @Schema(nullable = true)
    public String getUnavailableReason() {
        if (reviewReason != null) return reviewReason;
        if (refundStatus != null) return "REFUND_" + refundStatus.name();
        return eligible ? null : "CAPTURE_OR_RESERVATION_MISMATCH";
    }
}
