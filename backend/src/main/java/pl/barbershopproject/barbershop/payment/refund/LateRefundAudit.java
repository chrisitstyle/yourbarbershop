package pl.barbershopproject.barbershop.payment.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.audit.AuditLog;
import pl.barbershopproject.barbershop.audit.AuditLogRepository;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;

@Component
@RequiredArgsConstructor
public class LateRefundAudit {
    private final AuditLogRepository logs;
    private final ObjectMapper json;
    private final Clock clock;

    void record(ActionType action, String actor, long incidentId, Long paymentId, EntityType type, String reservation,
                BigDecimal amount, String currency, Long refundId, String result) {
        var details = json.createObjectNode().put("incidentId", incidentId).put("paymentId", paymentId)
                .put("amount", amount).put("currency", currency).put("refundId", refundId).put("result", result);
        logs.save(AuditLog.builder().action(action).actorEmail(actor).timestamp(clock.instant().atOffset(ZoneOffset.UTC))
                .entityType(type).entityId(reservation).details(details.toString()).build());
    }

    boolean previouslyConfirmed(PaymentRefund refund) {
        if (refund.getLateCaptureId() == null) return false;
        AuditLog original = logs.findById(refund.getLateCaptureId()).orElseThrow();
        return logs.countConfirmedLateRefunds(original.getEntityType().name(), original.getEntityId(),
                refund.getLateCaptureId().toString()) > 0;
    }

    PaymentStatus capturedStatus(PaymentRefund refund) {
        AuditLog original = logs.findById(refund.getLateCaptureId()).orElseThrow();
        return switch (json.readTree(original.getDetails()).path("previousPaymentStatus").asString("")) {
            case "WYGASLA" -> PaymentStatus.WYGASLA;
            case "NIEUDANA" -> PaymentStatus.NIEUDANA;
            // The late-capture webhook recorded a paid capture on a previously closed booking.
            case "OCZEKUJE_NA_PLATNOSC" -> PaymentStatus.OPLACONA;
            default -> throw new IllegalStateException("Unknown late capture payment status");
        };
    }

    void statusChanged(PaymentRefund refund) {
        if (refund.getLateCaptureId() == null) return;
        var payment = refund.getPayment();
        boolean registered = payment.isForOrder();
        Long reservation = registered ? payment.getOrder().getIdOrder() : payment.getGuestOrder().getIdGuestOrder();
        record(ActionType.LATE_REFUND_STATUS_CHANGED, "SYSTEM", refund.getLateCaptureId(), payment.getIdPayment(),
                registered ? EntityType.ORDER : EntityType.GUEST_ORDER, reservation.toString(), refund.getAmount(),
                refund.getCurrency(), refund.getIdPaymentRefund(), refund.getRefundStatus().name());
    }
}
