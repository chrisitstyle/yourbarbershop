package pl.barbershopproject.barbershop.payment.refund;

import com.fasterxml.jackson.annotation.JsonIgnore;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record LatePaymentIncident(long incidentId, Long paymentId, String reservationId, EntityType reservationType,
        PaymentMethod paymentMethod, BigDecimal amount, String currency, String paymentIntentId, Instant detectedAt,
        PaymentStatus paymentStatus, OrderStatus reservationStatus, Long refundId, RefundStatus refundStatus,
        String stripeRefundId, @JsonIgnore boolean eligible, String reviewReason, HandlingStatus handlingStatus) {

    public enum HandlingStatus { AWAITING_DECISION, INITIATED, PROCESSING, RESOLVED, NEEDS_REVIEW }

    public boolean isRefundAvailable() {
        return handlingStatus == HandlingStatus.AWAITING_DECISION;
    }

    public boolean isRecheckAvailable() {
        return eligible && (refundStatus == null && reviewReason != null || refundStatus == RefundStatus.REQUESTED
                || refundStatus == RefundStatus.SUBMITTING || refundStatus == RefundStatus.RECONCILIATION_REQUIRED);
    }

    public String getUnavailableReason() {
        if (reviewReason != null) return reviewReason;
        if (refundStatus != null) return "REFUND_" + refundStatus.name();
        return eligible ? null : "CAPTURE_OR_RESERVATION_MISMATCH";
    }
}
