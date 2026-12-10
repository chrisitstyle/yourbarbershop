package pl.barbershopproject.barbershop.payment.stripe.checkout;

import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;

import java.time.Instant;

/**
 * Contains details of an existing Stripe Checkout Session.
 *
 * <p>The data is retrieved from Stripe and is used to determine
 * whether a customer can continue an existing online payment.</p>
 *
 * @param sessionId identifier of the Stripe Checkout Session
 * @param status current lifecycle status of the Checkout Session
 * @param paymentStatus Stripe payment status associated with the session
 * @param checkoutUrl URL used to continue the checkout, when available
 * @param expiresAt expiration time of the Checkout Session
 */
public record StripeCheckoutSessionDetails(
        String sessionId,
        StripeCheckoutSessionStatus status,
        String paymentStatus,
        String checkoutUrl,
        Instant expiresAt
) {

    public String payableUrl(String expectedId, Instant now) {
        if (!expectedId.equals(sessionId)) {
            throw new IllegalStateException("Stripe zwrócił inną sesję Checkout");
        }
        if (status == StripeCheckoutSessionStatus.COMPLETE) {
            throw new PaymentLinkUnavailableException("Płatność została już zakończona");
        }
        if (!isOpen() || !now.isBefore(expiresAt)) {
            throw new PaymentLinkUnavailableException("Sesja płatności wygasła");
        }
        if (!"unpaid".equals(paymentStatus)) {
            throw new PaymentLinkUnavailableException("Sesja nie oczekuje na płatność");
        }
        if (checkoutUrl == null || checkoutUrl.isBlank()) {
            throw new IllegalStateException("Otwarta sesja Stripe nie zawiera adresu Checkout");
        }
        return checkoutUrl;
    }

    /**
     * Checks whether the Checkout Session is still open
     * and can potentially be used to continue payment.
     *
     * @return {@code true} when the session status is {@code OPEN}
     */
    public boolean isOpen() {
        return status == StripeCheckoutSessionStatus.OPEN;
    }
}
