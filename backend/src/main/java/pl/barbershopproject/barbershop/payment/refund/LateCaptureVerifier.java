package pl.barbershopproject.barbershop.payment.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class LateCaptureVerifier {
    private final StripeRefundClient stripe;
    private final Clock clock;

    /** A local verification result safe to expose in the incident and its audit trail. */
    static final class VerificationFailure extends IllegalStateException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        private VerificationFailure(String reason) {
            super(reason);
        }
    }

    /** A single succeeded PaymentIntent has at most one successful charge, exposed as latest_charge. */
    public StripeRefundClient.StripeRefundResponse verify(LatePaymentIncident incident) {
        String intentId = incident.paymentIntentId();
        long amount = PaymentAmountConverter.toMinorUnits(incident.amount(), incident.currency());
        String type = incident.paymentMethod().stripeCheckoutType();
        JsonNode intent = stripe.retrieveCapturedIntent(intentId);
        validateIntent(intent, incident, amount, type);
        JsonNode charge = intent.path("latest_charge");
        validateCharge(charge, intentId, amount, type);
        return verifyRefundHistory(incident, charge, amount);
    }

    private void validateIntent(JsonNode pi, LatePaymentIncident incident, long amount, String type) {
        String intentId = incident.paymentIntentId();
        if (pi == null || !matches(pi, "id", intentId) || !matches(pi, "object", "payment_intent")
                || !matches(pi, "status", "succeeded") || !matches(pi, "currency", "pln")
                || !matches(pi.path("metadata"), "paymentId", incident.paymentId().toString())
                || !money(pi, "amount_received", amount) || !money(pi, "amount", amount)
                || !pi.path("payment_method_types").isArray() || pi.path("payment_method_types").size() != 1
                || !type.equals(pi.path("payment_method_types").path(0).asString(null))) {
            throw new VerificationFailure("PAYMENT_INTENT_MISMATCH");
        }
    }

    private void validateCharge(JsonNode charge, String intentId, long amount, String type) {
        String chargeId = charge.path("id").asString("");
        if (!chargeId.startsWith("ch_") || !matches(charge, "object", "charge") || !matches(charge, "payment_intent", intentId)
                || !matches(charge, "status", "succeeded") || !matches(charge, "currency", "pln")
                || !flag(charge, "paid", true) || !flag(charge, "captured", true) || !flag(charge, "disputed", false)
                || !money(charge, "amount_captured", amount) || !money(charge, "amount", amount)
                || !matches(charge.path("payment_method_details"), "type", type)) {
            throw new VerificationFailure("CAPTURE_MISMATCH");
        }
    }

    private StripeRefundClient.StripeRefundResponse verifyRefundHistory(LatePaymentIncident incident, JsonNode charge,
                                                                        long amount) {
        String intentId = incident.paymentIntentId();
        String chargeId = charge.path("id").asString();
        var page = stripe.listRefundsForPaymentIntent(intentId, null);
        // Any partial or complex history requires individual review, including a truncated list.
        if (page == null || page.data() == null || !Boolean.FALSE.equals(page.hasMore()) || page.data().size() > 1) {
            throw new VerificationFailure("AMBIGUOUS_REFUND_HISTORY");
        }
        if (page.data().isEmpty()) {
            if (incident.stripeRefundId() != null) {
                throw new VerificationFailure("RECORDED_REFUND_MISSING");
            }
            if (!money(charge, "amount_refunded", 0) || !flag(charge, "refunded", false)) {
                throw new VerificationFailure("REFUND_BALANCE_MISMATCH");
            }
            if (incident.paymentMethod() == PaymentMethod.BLIK_ONLINE) {
                JsonNode created = charge.path("created");
                long now = clock.instant().getEpochSecond();
                if (!created.isIntegralNumber() || !created.canConvertToLong() || created.longValue() > now
                        || created.longValue() <= now - Duration.ofDays(730).toSeconds()) {
                    throw new VerificationFailure("BLIK_REFUND_WINDOW_UNVERIFIED_OR_EXPIRED");
                }
            }
            return null;
        }
        var refund = page.data().getFirst();
        if (refund == null || refund.id() == null || !refund.id().startsWith("re_")
                || !chargeId.equals(refund.charge()) || !intentId.equals(refund.paymentIntentId())
                || !"pln".equals(refund.currency()) || refund.amount() != amount
                || refund.status() == null) {
            throw new VerificationFailure("PARTIAL_OR_UNVERIFIED_REFUND");
        }
        if (incident.stripeRefundId() != null && !incident.stripeRefundId().equals(refund.id())) {
            throw new VerificationFailure("REFUND_ID_MISMATCH");
        }
        String owner = refund.metadata() == null ? null : refund.metadata().get("payment_refund_id");
        if (owner != null && (incident.refundId() == null || !owner.equals(incident.refundId().toString()))) {
            throw new VerificationFailure("REFUND_OWNER_MISMATCH");
        }
        boolean ourTerminalFailure = owner != null && Set.of("failed", "canceled").contains(refund.status());
        if (!ourTerminalFailure && !Set.of("succeeded", "pending", "requires_action").contains(refund.status())) {
            throw new VerificationFailure("UNVERIFIED_REFUND_STATUS");
        }
        boolean fullBalance = money(charge, "amount_refunded", amount);
        if ((!fullBalance && !money(charge, "amount_refunded", 0)) || !flag(charge, "refunded", fullBalance)) {
            throw new VerificationFailure("REFUND_BALANCE_MISMATCH");
        }
        if ("succeeded".equals(refund.status()) && !fullBalance) {
            throw new VerificationFailure("REFUND_BALANCE_MISMATCH");
        }
        return refund;
    }

    private boolean matches(JsonNode object, String field, String value) {
        return value != null && object.path(field).isString() && value.equals(object.path(field).stringValue());
    }

    private boolean money(JsonNode object, String field, long value) {
        JsonNode node = object.path(field);
        return node.isIntegralNumber() && node.canConvertToLong() && node.longValue() == value;
    }

    private boolean flag(JsonNode object, String field, boolean value) {
        JsonNode node = object.path(field);
        return node.isBoolean() && node.booleanValue() == value;
    }
}
