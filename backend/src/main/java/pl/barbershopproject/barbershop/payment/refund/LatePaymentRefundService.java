package pl.barbershopproject.barbershop.payment.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentRefundConflictException;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentVerificationUnavailableException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class LatePaymentRefundService {
    private final LatePaymentIncidentQuery incidents;
    private final LateCaptureVerifier verifier;
    private final LateRefundTransaction transactions;
    private final StripeRefundService refunds;
    private final RefundReconciliationService reconciliation;

    public LatePaymentIncident refund(long id, String actor) {
        var incident = incidents.get(id);
        if (incident.refundStatus() != null && !requiresVerification(incident.refundStatus())) {
            return incident;
        }
        if (!incident.eligible()) {
            transactions.recordIneligibleDecision(incident, actor);
            throw new LatePaymentRefundConflictException("CAPTURE_OR_RESERVATION_MISMATCH");
        }
        StripeRefundClient.StripeRefundResponse existing;
        try {
            existing = verifier.verify(incident);
        } catch (RestClientException ex) {
            var failure = new LatePaymentVerificationUnavailableException();
            transactions.blocked(incident, actor, failure.getMessage());
            throw failure;
        } catch (LateCaptureVerifier.VerificationFailure ex) {
            transactions.blocked(incident, actor, ex.getMessage());
            throw new LatePaymentRefundConflictException(ex.getMessage());
        }
        Long refundId = transactions.prepare(incident, existing, actor);
        if (refundId != null) {
            try {
                refunds.submitReservedRefund(refundId);
            } catch (RefundAlreadySubmittedException ignored) {
                // A concurrent administrator claimed the same reservation.
            } catch (RefundReconciliationRequiredException ex) {
                // Stripe may already have accepted the request, or Dashboard may have won the race.
                try {
                    reconciliation.reconcileRefund(refundId);
                } catch (IllegalStateException ignored) {
                    // The shared reconciliation service has persisted the uncertain outcome.
                }
            }
        }
        return incidents.get(id);
    }

    private boolean requiresVerification(RefundStatus status) {
        return switch (status) {
            case REQUESTED, SUBMITTING, RECONCILIATION_REQUIRED -> true;
            case SUCCEEDED, FAILED, CANCELED, PENDING, REQUIRES_ACTION -> false;
        };
    }
}
