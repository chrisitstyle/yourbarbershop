package pl.barbershopproject.barbershop.payment.refund;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.payment.Payment;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

import static org.springframework.http.HttpStatus.CONFLICT;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class LateRefundTransaction {
    private final JdbcClient jdbc;
    private final EntityManager em;
    private final LatePaymentIncidentQuery incidents;
    private final RefundTransactionService refunds;
    private final StripeRefundStatusSynchronizer synchronizer;
    private final LateRefundAudit audit;
    private final Clock clock;

    /** Only REQUESTED records can be claimed by the shared submission service. */
    public Long prepare(LatePaymentIncident verified, StripeRefundClient.StripeRefundResponse external, String actor) {
        LatePaymentIncident current = lockAndRead(verified);
        if (current.refundStatus() == RefundStatus.SUCCEEDED ||
                (current.refundStatus() != verified.refundStatus() && current.refundStatus() != RefundStatus.REQUESTED)) {
            // A webhook, worker or another administrator made progress during the remote read.
            return null;
        }
        if (!current.eligible() || !sameCapture(current, verified)) {
            throw new ResponseStatusException(CONFLICT, "Capture or reservation changed during Stripe verification");
        }
        PaymentRefund refund;
        if (current.refundId() == null) {
            Payment payment = em.getReference(Payment.class, current.paymentId());
            em.refresh(payment, LockModeType.PESSIMISTIC_WRITE);
            refund = refunds.persistReservation(payment, current.incidentId());
            record(current, actor, ActionType.LATE_REFUND_REQUESTED, refund.getIdPaymentRefund(),
                    external == null ? "REQUESTED" : "IMPORT_VERIFIED_STRIPE_REFUND");
        } else {
            refund = em.find(PaymentRefund.class, current.refundId(), LockModeType.PESSIMISTIC_WRITE);
            em.refresh(refund, LockModeType.PESSIMISTIC_WRITE);
        }
        if (external != null) {
            if (current.refundId() != null) {
                record(current, actor, ActionType.LATE_REFUND_RECHECKED, current.refundId(), "VERIFIED_STRIPE_REFUND");
            }
            synchronizer.synchronizeRefund(refund.getIdPaymentRefund(), external);
            clearReason(current);
            return null;
        }
        if (refund.getStripeRefundId() != null || !canSubmit(refund)) return null;
        if (refund.getRefundStatus() != RefundStatus.REQUESTED) {
            record(current, actor, ActionType.LATE_REFUND_RECHECKED, current.refundId(), "REPLAY_ORIGINAL_REQUEST");
        }
        refund.setRefundStatus(RefundStatus.REQUESTED);
        refund.setFailureReason(null);
        clearReason(current);
        return refund.getIdPaymentRefund();
    }

    private boolean canSubmit(PaymentRefund refund) {
        if (refund.submissionDeadline() != null && !clock.instant().isBefore(refund.submissionDeadline())) {
            if (refund.getRefundStatus() != RefundStatus.RECONCILIATION_REQUIRED) {
                refund.setRefundStatus(RefundStatus.RECONCILIATION_REQUIRED);
                audit.statusChanged(refund);
            }
            refund.setFailureReason("IDEMPOTENCY_WINDOW_ELAPSED");
            return false;
        }
        return switch (refund.getRefundStatus()) {
            case REQUESTED -> true;
            case SUBMITTING, RECONCILIATION_REQUIRED -> refund.getLastSubmissionAt() == null
                    || !clock.instant().isBefore(refund.getLastSubmissionAt().plus(Duration.ofMinutes(2)));
            default -> false;
        };
    }

    public void recordIneligibleDecision(LatePaymentIncident snapshot, String actor) {
        record(snapshot, actor, ActionType.LATE_REFUND_REVIEW_REQUIRED, snapshot.refundId(), "CAPTURE_OR_RESERVATION_MISMATCH");
    }

    public void blocked(LatePaymentIncident snapshot, String actor, String reason) {
        var current = lockAndRead(snapshot);
        if (current.refundStatus() != snapshot.refundStatus() || !Objects.equals(snapshot.refundId(), current.refundId())) {
            return;
        }
        jdbc.sql("UPDATE payment SET late_refund_review_reason=:reason WHERE id_payment=:id")
                .param("id", current.paymentId()).param("reason", reason).update();
        record(current, actor, ActionType.LATE_REFUND_REVIEW_REQUIRED, current.refundId(), reason);
    }

    private void clearReason(LatePaymentIncident current) {
        jdbc.sql("UPDATE payment SET late_refund_review_reason=NULL WHERE id_payment=:id")
                .param("id", current.paymentId()).update();
    }

    private LatePaymentIncident lockAndRead(LatePaymentIncident snapshot) {
        jdbc.sql("SELECT id_payment FROM payment WHERE id_payment=:id FOR UPDATE")
                .param("id", snapshot.paymentId()).query(Long.class).single();
        return incidents.get(snapshot.incidentId());
    }

    private boolean sameCapture(LatePaymentIncident current, LatePaymentIncident verified) {
        return Objects.equals(current.paymentId(), verified.paymentId()) && Objects.equals(current.paymentIntentId(), verified.paymentIntentId())
                && current.paymentMethod() == verified.paymentMethod() && current.amount().compareTo(verified.amount()) == 0
                && current.currency().equals(verified.currency()) && current.reservationType() == verified.reservationType()
                && current.reservationId().equals(verified.reservationId());
    }

    private void record(LatePaymentIncident incident, String actor, ActionType action, Long refundId, String result) {
        audit.record(action, actor, incident.incidentId(), incident.paymentId(), incident.reservationType(), incident.reservationId(),
                incident.amount(), incident.currency(), refundId, result);
    }
}
