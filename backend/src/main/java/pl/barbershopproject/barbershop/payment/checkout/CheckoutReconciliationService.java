package pl.barbershopproject.barbershop.payment.checkout;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientResponseException;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutService;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService.CheckoutOutcome;

import java.time.Clock;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(propagation = Propagation.NEVER)
public class CheckoutReconciliationService {
    private final CheckoutAttemptStore attempts;
    private final StripeCheckoutService stripe;
    private final Clock clock;

    public void reconcile(long id) {
        CheckoutAttemptStore.Work work = attempts.claim(id);
        if (work == null) {
            return;
        }
        try {
            String sessionId = work.sessionId();
            if (sessionId == null) {
                sessionId = stripe.submit(work.post()).sessionId();
                attempts.recovered(work, sessionId);
            }
            if (!clock.instant().isBefore(work.deadline()) && close(id, sessionId) == CheckoutOutcome.UNKNOWN) {
                attempts.reviewUnknown(work);
            }
        } catch (RuntimeException exception) {
            // Stripe response bodies can contain customer data. Persist only a classification.
            log.warn("Checkout reconciliation failed for payment {} ({})", id, exception.getClass().getSimpleName());
            attempts.failed(work, "STRIPE_VERIFICATION_FAILED");
        }
    }

    public CheckoutOutcome resolveIncident(long id, String sessionId) {
        String known = attempts.requireIncident(id);
        if (known != null && !known.equals(sessionId)) {
            throw new IllegalArgumentException("Conflicting Checkout Session ID");
        }
        return close(id, sessionId);
    }

    private CheckoutOutcome close(long id, String sessionId) {
        CheckoutOutcome outcome = inspect(id, sessionId);
        if (outcome != CheckoutOutcome.OPEN) {
            return outcome;
        }
        try {
            stripe.expire(sessionId);
        } catch (RestClientResponseException exception) {
            // If Checkout completed or expired concurrently, the GET determines which won.
            if (!exception.getStatusCode().is4xxClientError()) {
                throw exception;
            }
        }
        CheckoutOutcome verified = inspect(id, sessionId);
        return verified == CheckoutOutcome.OPEN ? CheckoutOutcome.UNKNOWN : verified;
    }

    private CheckoutOutcome inspect(long id, String sessionId) {
        return attempts.applySession(id, sessionId, stripe.fetch(sessionId));
    }
}
