package pl.barbershopproject.barbershop.admin.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Current payment and reservation state shared by the incident list and detail endpoints.
 *
 * @param idPayment payment identifier used to look up this incident
 * @param reservationId linked order identifier, if present
 * @param reservationType order source, {@code ORDER} or {@code GUEST_ORDER}
 * @param reservationStatus current status of the linked order, if present
 * @param paymentMethod method selected for the payment
 * @param paymentStatus current payment status, including terminal states on detail reads
 * @param amount amount in the payment currency
 * @param currency payment currency code
 * @param detectedAt time the incident was detected, possibly absent on legacy records
 * @param attemptCount recorded number of reconciliation attempts
 * @param paymentIntentId Stripe payment intent identifier, if known
 * @param absenceAvailable whether manual confirmation of absence is currently available
 * @param captured whether a payment timestamp has been recorded
 * @param stripeCheckoutSessionId Stripe Checkout session identifier, if known
 * @param checkoutHoldUntil reservation hold deadline, if known
 * @param checkoutReviewDueAt deadline for administrator intervention
 * @param checkoutReviewReason recorded reason for escalation, if known
 */
@Schema(name = "CheckoutIncident")
// Preserve the property order previously emitted by the Spring Data projection.
@JsonPropertyOrder({
        "absenceAvailable", "amount", "attemptCount", "captured", "checkoutHoldUntil",
        "checkoutReviewDueAt", "checkoutReviewReason", "currency", "detectedAt", "idPayment",
        "paymentIntentId", "paymentMethod", "paymentStatus", "reservationId", "reservationStatus",
        "reservationType", "stripeCheckoutSessionId"
})
public record AdminCheckoutIncidentResponseDTO(
        Long idPayment,
        Long reservationId,
        String reservationType,
        OrderStatus reservationStatus,
        PaymentMethod paymentMethod,
        PaymentStatus paymentStatus,
        BigDecimal amount,
        String currency,
        Instant detectedAt,
        int attemptCount,
        String paymentIntentId,
        boolean absenceAvailable,
        boolean captured,
        String stripeCheckoutSessionId,
        Instant checkoutHoldUntil,
        Instant checkoutReviewDueAt,
        String checkoutReviewReason
) {}
