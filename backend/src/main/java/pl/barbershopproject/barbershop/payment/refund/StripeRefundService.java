package pl.barbershopproject.barbershop.payment.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;

import java.time.Clock;

/**
 * Coordinates full Stripe refunds without holding a database transaction
 * during external HTTP requests.
 */
@Service
@RequiredArgsConstructor
public class StripeRefundService {

    private final LateCaptureVerifier lateVerifier;
    private final LatePaymentIncidentQuery incidents;
    private final Clock clock;
    private final StripeRefundClient stripeRefundClient;
    private final RefundTransactionService refundTransactionService;
    private final StripeRefundStatusSynchronizer refundStatusSynchronizer;


    public RefundResult requestFullRefund(Long paymentId) {
        RefundTransactionService.RefundReservation refundReservation = refundTransactionService
                .reserveFullRefund(paymentId);

        return submitReservedRefund(refundReservation.refundId());
    }

    /**
     * Submits a previously reserved refund to Stripe.
     * Prevents repeated submissions of the same refund operation.
     */
    public RefundResult submitReservedRefund(Long refundId) {
        RefundTransactionService.RefundReservation refundReservation =
                refundTransactionService.claimRefundForSubmission(refundId)
                        .orElseThrow(RefundAlreadySubmittedException::new);

        try {
            if (refundReservation.incidentId() != null) {
                var existing = verifyLateReservation(refundReservation);
                if (existing != null) return refundStatusSynchronizer.synchronizeRefund(refundId, existing);
                if (!clock.instant().isBefore(refundReservation.safeUntil())) {
                    throw new IllegalStateException("Stripe idempotency window elapsed");
                }
            } else {
                validatePaymentIntent(stripeRefundClient.retrievePaymentIntent(refundReservation.paymentIntentId()),
                        refundReservation);
            }

            StripeRefundClient.StripeRefundResponse stripeRefund = stripeRefundClient.createFullRefund(
                            refundReservation.paymentIntentId(),
                            refundReservation.amountInMinorUnits(),
                            refundReservation.idempotencyKey(),
                            refundReservation.refundId());

            validateStripeRefund(stripeRefund, refundReservation);

            return refundStatusSynchronizer.synchronizeRefund(refundReservation.refundId(), stripeRefund);

        } catch (RestClientException | IllegalStateException exception) {
            refundTransactionService.markReconciliationRequired(refundReservation.refundId(), refundReservation.claimVersion());

            throw new RefundReconciliationRequiredException(exception);
        }
    }

    private StripeRefundClient.StripeRefundResponse verifyLateReservation(RefundTransactionService.RefundReservation reservation) {
        var current = incidents.get(reservation.incidentId());
        if (!current.eligible() || !reservation.refundId().equals(current.refundId())
                || !current.paymentIntentId().equals(reservation.paymentIntentId())
                || !current.currency().equalsIgnoreCase(reservation.currency())
                || PaymentAmountConverter.toMinorUnits(current.amount(), current.currency()) != reservation.amountInMinorUnits()) {
            throw new IllegalStateException("Late capture changed");
        }
        return lateVerifier.verify(current);
    }


    private void validatePaymentIntent(
            StripeRefundClient.StripePaymentIntentResponse paymentIntent,
            RefundTransactionService.RefundReservation refundReservation
    ) {
        if (paymentIntent == null
                || !refundReservation.paymentIntentId()
                .equals(paymentIntent.id())
                || !"succeeded".equals(paymentIntent.status())
                || paymentIntent.amountReceived()
                != refundReservation.amountInMinorUnits()
                || !refundReservation.currency()
                .equalsIgnoreCase(paymentIntent.currency())) {

            throw new IllegalStateException("Stripe PaymentIntent does not match the stored payment");
        }
    }

    private void validateStripeRefund(
            StripeRefundClient.StripeRefundResponse stripeResponse,
            RefundTransactionService.RefundReservation refundReservation
    ) {
        if (stripeResponse == null
                || stripeResponse.id() == null
                || stripeResponse.id().isBlank()
                || !refundReservation.paymentIntentId()
                .equals(stripeResponse.paymentIntentId())
                || stripeResponse.amount()
                != refundReservation.amountInMinorUnits()
                || !refundReservation.currency()
                .equalsIgnoreCase(stripeResponse.currency())) {

            throw new IllegalStateException("Stripe refund response does not match the requested refund");
        }
    }
}
