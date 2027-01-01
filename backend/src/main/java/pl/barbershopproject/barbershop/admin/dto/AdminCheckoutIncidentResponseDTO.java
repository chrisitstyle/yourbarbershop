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
@Schema(name = "CheckoutIncident",
        requiredProperties = {
                "absenceAvailable", "amount", "attemptCount", "captured", "checkoutHoldUntil", "checkoutReviewDueAt",
                "checkoutReviewReason", "currency", "detectedAt", "idPayment", "paymentIntentId", "paymentMethod",
                "paymentStatus", "reservationId", "reservationStatus", "reservationType", "stripeCheckoutSessionId"
        })
// Preserve the property order previously emitted by the Spring Data projection.
@JsonPropertyOrder({
        "absenceAvailable", "amount", "attemptCount", "captured", "checkoutHoldUntil",
        "checkoutReviewDueAt", "checkoutReviewReason", "currency", "detectedAt", "idPayment",
        "paymentIntentId", "paymentMethod", "paymentStatus", "reservationId", "reservationStatus",
        "reservationType", "stripeCheckoutSessionId"
})
public record AdminCheckoutIncidentResponseDTO(
        @Schema(example = "47") Long idPayment,
        @Schema(example = "18", nullable = true) Long reservationId,
        @Schema(description = "ORDER or GUEST_ORDER", example = "ORDER") String reservationType,
        @Schema(example = "NOWE", nullable = true) OrderStatus reservationStatus,
        @Schema(example = "KARTA_ONLINE") PaymentMethod paymentMethod,
        @Schema(example = "OCZEKUJE_NA_PLATNOSC") PaymentStatus paymentStatus,
        @Schema(example = "80.00") BigDecimal amount,
        @Schema(example = "PLN") String currency,
        @Schema(example = "2027-08-10T10:30:00Z", nullable = true) Instant detectedAt,
        @Schema(description = "Number of reconciliation attempts", example = "3") int attemptCount,
        @Schema(example = "pi_123456789", nullable = true) String paymentIntentId,
        @Schema(description = "Whether the absence of a payment can be confirmed manually now", example = "false")
        boolean absenceAvailable,
        @Schema(description = "Whether the payment time is recorded", example = "false") boolean captured,
        @Schema(example = "cs_test_a1b2c3d4e5", nullable = true) String stripeCheckoutSessionId,
        @Schema(description = "Reservation hold deadline", example = "2027-08-10T10:15:00Z", nullable = true)
        Instant checkoutHoldUntil,
        @Schema(description = "Deadline for the administrator's intervention", example = "2027-08-12T10:30:00Z")
        Instant checkoutReviewDueAt,
        @Schema(description = "Reason for escalation, if recorded", example = "RETRY_LIMIT", nullable = true)
        String checkoutReviewReason
) {}
