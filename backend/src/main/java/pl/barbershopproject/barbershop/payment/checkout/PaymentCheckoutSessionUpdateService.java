package pl.barbershopproject.barbershop.payment.checkout;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentRepository;

import java.util.NoSuchElementException;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class PaymentCheckoutSessionUpdateService implements PaymentCheckoutSessionUpdater {

    private static final String PAYMENT_NOT_FOUND_MESSAGE = "Nie znaleziono płatności o ID: ";

    private final PaymentRepository paymentRepository;
    private final EntityManager entityManager;

    @Override
    // runs the session ID update in a separate transaction after the order transaction has committed
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void assignSession(Long paymentId, String sessionId) {
        Objects.requireNonNull(paymentId,"Payment ID nie może być null");

        String requiredSessionId = Objects.requireNonNull(sessionId,
                "Stripe Checkout session ID nie może być null");

        if (requiredSessionId.isBlank()) {
            throw new IllegalArgumentException("Stripe Checkout session ID nie może być pusty");
        }

        Payment payment = paymentRepository.findForUpdateByIdPayment(paymentId)
                .orElseThrow(() -> new NoSuchElementException(
                        PAYMENT_NOT_FOUND_MESSAGE + paymentId
                ));

        entityManager.refresh(payment, LockModeType.PESSIMISTIC_WRITE);
        if (!payment.getPaymentMethod().isOnlinePayment()) {
            throw new IllegalStateException("Sesję Stripe można przypisać tylko do płatności online");
        }

        String currentSessionId = payment.getStripeCheckoutSessionId();

        if (currentSessionId == null) {
            payment.bindVerifiedCheckoutSession(requiredSessionId);
            paymentRepository.save(payment);
            return;
        }

        if (currentSessionId.equals(requiredSessionId)) {
            return;
        }

        throw new IllegalStateException("Płatność o ID: " + paymentId + " ma już przypisaną inną sesję Stripe"
        );
    }
}
