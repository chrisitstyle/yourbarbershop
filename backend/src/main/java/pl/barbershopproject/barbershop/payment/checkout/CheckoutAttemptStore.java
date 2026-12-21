package pl.barbershopproject.barbershop.payment.checkout;

import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.checkout.exception.CheckoutIncidentConflictException;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
@Transactional
public class CheckoutAttemptStore {
    public static final Duration ABSENCE_WAIT = Duration.ofHours(48);
    private final PaymentRepository payments;
    private final CheckoutReconciliationProperties settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final EntityManager entityManager;
    private final StripeWebhookService lifecycle;

    public record Start(CheckoutPost post, String existingSessionId) {}

    public Start begin(long id, String key, Map<String, String> parameters) {
        Payment payment = lock(id);
        Instant now = clock.instant();
        if (!pending(payment) || payment.getCheckoutHoldUntil() == null || !now.isBefore(payment.getCheckoutHoldUntil())
                || payment.getCheckoutReviewDueAt() != null
                || orderStatus(payment) != OrderStatus.NOWE) {
            throw new PaymentLinkUnavailableException("Sesja nie jest dostępna do utworzenia");
        }
        if (payment.getStripeCheckoutSessionId() != null) {
            return new Start(null, payment.getStripeCheckoutSessionId());
        }
        if (payment.getCheckoutAttemptStartedAt() != null) {
            CheckoutPost original = original(payment);
            if (original == null || !original.canReplay(now)) {
                throw new PaymentLinkUnavailableException("Nie można bezpiecznie ponowić żądania Checkout");
            }
            return new Start(original, null);
        }
        CheckoutPost post = new CheckoutPost(key, parameters, now);
        payment.setCheckoutOriginalForm(json.writeValueAsString(post));
        payment.setCheckoutAttemptStartedAt(now);
        payment.setCheckoutNextCheckAt(earlier(payment.getCheckoutHoldUntil(), now.plus(settings.retryDelay())));
        return new Start(post, null);
    }

    public record Work(long paymentId, int attempt, Instant leaseUntil, Instant deadline, String sessionId, CheckoutPost post) {}

    /** Commit the claim before any I/O. Stale results cannot overwrite a newer claim. */
    @RetryOnDeadlock
    public Work claim(long id) {
        Payment payment = lock(id);
        Instant now = clock.instant();
        if (!pending(payment) || payment.getCheckoutNextCheckAt() == null || payment.getCheckoutNextCheckAt().isAfter(now)) {
            return null;
        }
        boolean expired = !now.isBefore(payment.getCheckoutHoldUntil());
        if (payment.getStripeCheckoutSessionId() != null && !expired) {
            payment.setCheckoutNextCheckAt(payment.getCheckoutHoldUntil());
            return null;
        }
        if (payment.getCheckoutAttemptStartedAt() == null && payment.getStripeCheckoutSessionId() == null
                && payment.getStripePaymentIntentId() == null && expired) {
            // Every POST path commits begin() first, including the original customer request.
            lifecycle.expireUnpaidReservation(payment);
            return null;
        }
        if (payment.getCheckoutAttemptCount() >= settings.maxAttempts()) {
            review(payment, "RETRY_LIMIT");
            return null;
        }
        CheckoutPost post;
        try {
            post = payment.getStripeCheckoutSessionId() == null ? original(payment) : null;
        } catch (JacksonException ex) {
            review(payment, "ORIGINAL_POST_UNAVAILABLE");
            return null;
        }
        if (payment.getStripeCheckoutSessionId() == null && (post == null || !post.canReplay(now))) {
            review(payment, "ORIGINAL_POST_UNAVAILABLE");
            return null;
        }
        payment.setCheckoutAttemptCount(payment.getCheckoutAttemptCount() + 1);
        Instant leaseUntil = now.plus(settings.retryDelay()).truncatedTo(ChronoUnit.MICROS);
        payment.setCheckoutNextCheckAt(leaseUntil);
        return new Work(id, payment.getCheckoutAttemptCount(), leaseUntil, payment.getCheckoutHoldUntil(), payment.getStripeCheckoutSessionId(), post);
    }

    public void recovered(Work work, String sessionId) {
        Payment payment = lock(work.paymentId());
        if (current(payment, work)) {
            payment.bindVerifiedCheckoutSession(sessionId);
            if (clock.instant().isBefore(payment.getCheckoutHoldUntil())) {
                payment.setCheckoutAttemptCount(0);
                payment.setCheckoutNextCheckAt(payment.getCheckoutHoldUntil());
            }
        }
    }

    public void failed(Work work, String reason) {
        Payment payment = lock(work.paymentId());
        if (current(payment, work) && payment.getCheckoutAttemptCount() >= settings.maxAttempts()) {
            review(payment, reason);
        }
    }

    public void reviewUnknown(Work work) {
        Payment payment = lock(work.paymentId());
        if (current(payment, work)) {
            review(payment, "STRIPE_STATE_UNRESOLVED");
        }
    }

    @RetryOnDeadlock
    public void confirmNoSession(long id, String actor, String evidence) {
        Payment payment = lock(id);
        // Even a replay at the end of our 23h window could have created a 24h session.
        if (!pending(payment) || payment.getCheckoutReviewDueAt() == null || payment.getStripeCheckoutSessionId() != null
                || payment.getStripePaymentIntentId() != null || payment.getCheckoutAttemptStartedAt() == null
                || clock.instant().isBefore(payment.getCheckoutAttemptStartedAt().plus(ABSENCE_WAIT))) {
            throw new CheckoutIncidentConflictException("Brak podstaw do ręcznego zamknięcia płatności");
        }
        payment.setCheckoutReviewResolution(actor + " | " + clock.instant() + " | " + evidence);
        lifecycle.expireUnpaidReservation(payment);
    }

    @RetryOnDeadlock
    public StripeWebhookService.CheckoutOutcome applySession(long id, String sessionId, JsonNode session) {
        Payment payment = lock(id);
        if (payment.isForOrder()) {
            entityManager.refresh(payment.getOrder(), LockModeType.PESSIMISTIC_WRITE);
        } else {
            entityManager.refresh(payment.getGuestOrder(), LockModeType.PESSIMISTIC_WRITE);
        }
        return lifecycle.reconcileSession(payment, sessionId, session);
    }

    public String requireIncident(long id) {
        Payment payment = lock(id);
        if (!pending(payment) || payment.getCheckoutReviewDueAt() == null || clock.instant().isBefore(payment.getCheckoutHoldUntil())) {
            throw new CheckoutIncidentConflictException("Brak incydentu po terminie płatności");
        }
        return payment.getStripeCheckoutSessionId();
    }

    private boolean current(Payment payment, Work work) {
        return pending(payment) && payment.getCheckoutReviewDueAt() == null && payment.getCheckoutAttemptCount() == work.attempt()
                && work.leaseUntil().equals(payment.getCheckoutNextCheckAt());
    }

    private void review(Payment payment, String reason) {
        Instant detectedAt = clock.instant();
        payment.setCheckoutReviewStartedAt(detectedAt);
        payment.setCheckoutReviewDueAt(detectedAt.plus(settings.interventionTime()));
        payment.setCheckoutReviewReason(reason);
        payment.setCheckoutNextCheckAt(null);
    }

    private CheckoutPost original(Payment payment) {
        return payment.getCheckoutOriginalForm() == null ? null : json.readValue(payment.getCheckoutOriginalForm(), CheckoutPost.class);
    }

    private boolean pending(Payment payment) {
        return payment.getPaymentMethod().isOnlinePayment() && payment.getPaymentStatus() == PaymentStatus.OCZEKUJE_NA_PLATNOSC
                && payment.getPaidAt() == null;
    }

    private OrderStatus orderStatus(Payment payment) {
        return payment.isForOrder() ? payment.getOrder().getOrderStatus() : payment.getGuestOrder().getOrderStatus();
    }

    private Payment lock(long id) {
        Payment payment = payments.findForUpdateByIdPayment(id).orElseThrow(NoSuchElementException::new);
        entityManager.refresh(payment, LockModeType.PESSIMISTIC_WRITE);
        return payment;
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }
}
