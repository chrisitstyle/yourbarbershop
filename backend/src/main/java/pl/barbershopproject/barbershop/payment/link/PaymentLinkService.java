package pl.barbershopproject.barbershop.payment.link;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.payment.*;
import pl.barbershopproject.barbershop.payment.link.exception.InvalidPaymentLinkTokenException;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutService;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutSessionDetails;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import pl.barbershopproject.barbershop.payment.dto.PaymentLinkStatusDTO;

import java.time.Clock;
import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Resolves signed customer payment links to an active Stripe Checkout URL.
 *
 * <p>The service verifies the payment link, validates the current payment
 * and reservation state, and either reuses an existing open Checkout Session
 * or recreates checkout when no Stripe session was previously persisted.</p>
 */
@Service
@RequiredArgsConstructor
public class PaymentLinkService {

    private final PaymentLinkTokenService paymentLinkTokenService;
    private final PaymentLinkPaymentQueryService paymentQueryService;
    private final PaymentCheckout paymentCheckout;
    private final StripeCheckoutService stripeCheckoutService;
    private final Clock clock;

    /**
     * Resolves a payment link token to a Stripe Checkout URL.
     *
     * @param token signed payment link token
     * @return URL of the active Stripe Checkout Session
     * @throws InvalidPaymentLinkTokenException when the token is invalid or expired
     * @throws PaymentLinkUnavailableException when the reservation can no longer
     * be paid through the link
     */
    public String resolveCheckoutUrl(String token) {
        PaymentLinkToken paymentLinkToken = paymentLinkTokenService.verifyToken(token);

        return resolveForPayment(paymentLinkToken.paymentId());
    }

    public PaymentLinkStatusDTO getStatus(String token) {
        var payment = paymentQueryService.getPayment(paymentLinkTokenService.verifyToken(token).paymentId());
        return new PaymentLinkStatusDTO(payment.holdUntil(), clock.instant(), payment.checkoutRequest().paymentStatus(),
                payment.orderStatus(), payment.reviewDueAt() != null);
    }

    /** Resolves Checkout for a verified link or an already authorized reservation request. */
    public String resolveForPayment(Long paymentId) {
        PaymentLinkPaymentData payment = paymentQueryService.getPayment(paymentId);

        validatePayment(payment);

        String sessionId = payment.stripeCheckoutSessionId();

        String url = sessionId == null ? createCheckout(payment) : resolveExistingCheckout(sessionId);
        requirePayable(paymentId);
        return url;
    }

    public void requirePayable(Long paymentId) {
        validatePayment(paymentQueryService.getPayment(paymentId));
    }

    private void validatePayment(
            PaymentLinkPaymentData payment
    ) {
        PaymentCheckoutRequest checkoutRequest = payment.checkoutRequest();

        if (!checkoutRequest.requiresOnlineCheckout()) {
            throw new PaymentLinkUnavailableException(
                    "Link jest dostępny tylko dla płatności online"
            );
        }

        if (payment.orderStatus() == OrderStatus.ANULOWANE) {
            throw new PaymentLinkUnavailableException(
                    "Nie można opłacić anulowanej wizyty"
            );
        }

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (!payment.visitDate().isAfter(now)) {
            throw new PaymentLinkUnavailableException(
                    "Nie można opłacić wizyty, której termin już minął");
        }

        switch (checkoutRequest.paymentStatus()) {
            case OCZEKUJE_NA_PLATNOSC -> {
                if (payment.reviewDueAt() != null || payment.holdUntil() == null || !clock.instant().isBefore(payment.holdUntil())) {
                    throw new PaymentLinkUnavailableException("Minął termin płatności online");
                }
            }
            case OPLACONA -> throw new PaymentLinkUnavailableException(
                    "Płatność została już opłacona"
            );
            case WYGASLA -> throw new PaymentLinkUnavailableException(
                    "Sesja płatności wygasła"
            );
            case ZWROCONA -> throw new PaymentLinkUnavailableException(
                    "Płatność została zwrócona"
            );
            case NIE_WYMAGANA -> throw new PaymentLinkUnavailableException(
                    "Ta rezerwacja nie wymaga płatności online"
            );
            case NIEUDANA -> throw new PaymentLinkUnavailableException(
                    "Płatność nie może zostać ponowiona"
            );
        }
    }

    private String createCheckout(
            PaymentLinkPaymentData payment
    ) {
        String checkoutUrl = paymentCheckout
                .createCheckoutIfRequired(
                        payment.checkoutRequest()
                );

        if (checkoutUrl == null || checkoutUrl.isBlank()) {
            throw new IllegalStateException(
                    "Nie udało się utworzyć adresu Stripe Checkout");
        }

        return checkoutUrl;
    }

    private String resolveExistingCheckout(
            String sessionId) {
        StripeCheckoutSessionDetails session = stripeCheckoutService.retrieveCheckoutSession(
                        sessionId);

        return session.payableUrl(sessionId, clock.instant());
    }
}
