package pl.barbershopproject.barbershop.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Response returned when a payment link is successfully resolved
 * to an active Stripe Checkout Session.
 *
 * @param checkoutUrl URL used to continue the online payment
 */
@Schema(requiredProperties = {"checkoutUrl"})
public record PaymentLinkCheckoutResponseDTO(
        String checkoutUrl) { }
