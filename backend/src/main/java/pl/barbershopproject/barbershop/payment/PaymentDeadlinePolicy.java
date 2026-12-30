package pl.barbershopproject.barbershop.payment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationProperties;
import pl.barbershopproject.barbershop.payment.exception.OnlinePaymentUnavailableException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Reserves the full configured payment window for a new online booking.
 * The local hold deadline is independent of the Stripe Checkout session lifetime.
 * Existing payments and idempotent replays keep their stored deadlines.
 */
@Component
@RequiredArgsConstructor
public class PaymentDeadlinePolicy {

    private final Clock clock;
    private final CheckoutReconciliationProperties checkoutProperties;

    /**
     * @return the minimum lead time for a new online payment, also used as its hold duration
     */
    public Duration requiredLeadTime() {
        return checkoutProperties.hold();
    }

    /**
     * Interprets the visit in Europe/Warsaw and compares instants so daylight saving
     * transitions do not change the elapsed payment window. Equality is allowed.
     *
     * @param paymentMethod method selected for the new reservation
     * @param visitStart salon-local appointment start
     * @return payment data based on a single clock reading
     * @throws OnlinePaymentUnavailableException if the online hold would end after the visit starts
     */
    public PaymentCreationContext preparePayment(PaymentMethod paymentMethod, LocalDateTime visitStart) {
        Objects.requireNonNull(paymentMethod, "PaymentMethod nie może być null");
        Instant currentTime = clock.instant();
        if (!paymentMethod.isOnlinePayment()) {
            return new PaymentCreationContext(paymentMethod, currentTime, null);
        }

        Duration checkoutHold = requiredLeadTime();
        Instant paymentDeadline = currentTime.plus(checkoutHold);
        Instant visitInstant = visitStart.atZone(BUSINESS_ZONE).toInstant();

        if (visitInstant.isBefore(paymentDeadline)) {
            throw new OnlinePaymentUnavailableException(checkoutHold);
        }

        return new PaymentCreationContext(paymentMethod, currentTime, paymentDeadline);
    }

    /**
     * Validated payment data shared by the booking transaction and payment persistence.
     *
     * @param paymentMethod selected payment method
     * @param initiatedAt reference instant for payment creation
     * @param checkoutHoldUntil local hold deadline, or null for payment at the salon
     */
    public record PaymentCreationContext(PaymentMethod paymentMethod, Instant initiatedAt, Instant checkoutHoldUntil) {
    }
}
