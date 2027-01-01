package pl.barbershopproject.barbershop.payment.refund;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentIncidentNotFoundException;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LatePaymentIncidentQuery {
    private final JdbcClient jdbc;

    private static final String FROM = """
             FROM audit_logs a
             LEFT JOIN payment p ON p.id_payment=CAST(a.details->>'$.paymentId' AS UNSIGNED)
             LEFT JOIN user_order o ON o.id_order=p.id_order
             LEFT JOIN guest_order g ON g.id_guest_order=p.id_guest_order
             LEFT JOIN payment_refund r ON r.late_capture_id=a.id AND r.id_payment=p.id_payment
             WHERE a.action='PAYMENT_CAPTURE_REQUIRES_REVIEW'
            """;
    private static final String SELECT = """
            SELECT a.id incident_id,p.id_payment payment_id,a.entity_id reservation_id,a.entity_type reservation_type,
              p.payment_method,p.amount,p.currency,p.stripe_payment_intent_id payment_intent_id,a.timestamp detected_at,
              p.payment_status,COALESCE(o.order_status,g.order_status) reservation_status,
              r.id_payment_refund refund_id,r.refund_status,r.stripe_refund_id,
              COALESCE(a.actor_email='SYSTEM' AND p.paid_at IS NOT NULL AND p.amount>0 AND UPPER(p.currency)='PLN'
                AND p.payment_method IN ('KARTA_ONLINE','BLIK_ONLINE')
                AND JSON_TYPE(a.details->'$.paymentId')='INTEGER'
                AND JSON_TYPE(a.details->'$.amount') IN ('DOUBLE','INTEGER','DECIMAL')
                AND CAST(p.id_payment AS CHAR)=a.details->>'$.paymentId'
                AND REGEXP_LIKE(p.stripe_payment_intent_id,'^pi_[A-Za-z0-9_]+$','c')
                AND BINARY p.stripe_payment_intent_id=BINARY JSON_UNQUOTE(JSON_EXTRACT(a.details,'$.paymentIntentId'))
                AND CAST(p.amount AS DECIMAL(12,2))=JSON_EXTRACT(a.details,'$.amount')
                AND p.currency=a.details->>'$.currency' AND a.details->>'$.orderStatus'='ANULOWANE'
                AND COALESCE(o.order_status,g.order_status)='ANULOWANE'
                AND ((a.entity_type='ORDER' AND a.entity_id=CAST(o.id_order AS CHAR) AND g.id_guest_order IS NULL)
                 OR (a.entity_type='GUEST_ORDER' AND a.entity_id=CAST(g.id_guest_order AS CHAR) AND o.id_order IS NULL))
                AND ((p.payment_status IN ('WYGASLA','NIEUDANA') AND p.payment_status=a.details->>'$.previousPaymentStatus')
                 OR (p.payment_status='OPLACONA' AND a.details->>'$.previousPaymentStatus'='OCZEKUJE_NA_PLATNOSC'))
                AND (r.id_payment_refund IS NULL OR (r.amount=p.amount AND r.currency=p.currency))
                AND NOT EXISTS (SELECT 1 FROM payment_refund other WHERE other.id_payment=p.id_payment
                  AND (other.late_capture_id IS NULL OR other.late_capture_id<>a.id)), false) eligible,
              CASE WHEN r.refund_status='SUCCEEDED' THEN NULL ELSE COALESCE(p.late_refund_review_reason,r.failure_reason) END review_reason
            """;

    // Both the page filter and the detail DTO use this projection of the current refund.
    private static final String WITH_INCIDENTS = "WITH captures AS (" + SELECT + FROM + """
            ), incidents AS (
              SELECT captures.*, CASE
                WHEN refund_status='SUCCEEDED' THEN 'RESOLVED'
                WHEN refund_status IS NULL AND eligible AND review_reason IS NULL THEN 'AWAITING_DECISION'
                WHEN refund_status IN ('REQUESTED','SUBMITTING') AND eligible AND review_reason IS NULL THEN 'INITIATED'
                WHEN refund_status='PENDING' AND eligible THEN 'PROCESSING'
                ELSE 'NEEDS_REVIEW' END handling_status
              FROM captures
            )
            """;

    /**
     * Page and count share a constant predicate. Only named parameters carry request
     * values, including the pagination bounds. The ordering is fixed by the API.
     */
    private static final String FILTERED_INCIDENTS = """
             FROM incidents WHERE (:type IS NULL OR reservation_type=:type)
               AND (:reservation IS NULL OR reservation_id=:reservation)
               AND (:method IS NULL OR payment_method=:method)
               AND (:status IS NULL OR handling_status=:status)
            """;
    private static final String LIST_SQL = WITH_INCIDENTS + "SELECT *" + FILTERED_INCIDENTS
            + " ORDER BY incident_id DESC LIMIT :limit OFFSET :offset";
    private static final String COUNT_SQL = WITH_INCIDENTS + "SELECT COUNT(*)" + FILTERED_INCIDENTS;

    public LatePaymentIncident get(long id) {
        return jdbc.sql(WITH_INCIDENTS + "SELECT * FROM incidents WHERE incident_id=:id")
                .param("id", id).query(LatePaymentIncident.class)
                .optional().orElseThrow(LatePaymentIncidentNotFoundException::new);
    }

    @Schema(requiredProperties = {"items", "page", "size", "totalElements"})
    public record IncidentPage(
            List<LatePaymentIncident> items,
            @Schema(description = "Zero-based page index", example = "0") int page,
            @Schema(description = "Maximum number of incidents on the page", example = "50") int size,
            @Schema(description = "Number of incidents matching the filters", example = "1") long totalElements
    ) {}

    public IncidentPage list(EntityType type, Long reservationId, PaymentMethod method,
                             LatePaymentIncident.HandlingStatus status, int page, int size) {
        var paging = PageRequest.of(page, size);
        var params = new MapSqlParameterSource()
                .addValue("type", type == null ? null : type.name())
                .addValue("reservation", reservationId == null ? null : reservationId.toString())
                .addValue("method", method == null ? null : method.name())
                .addValue("status", status == null ? null : status.name())
                .addValue("limit", size).addValue("offset", paging.getOffset());
        var items = jdbc.sql(LIST_SQL)
                .paramSource(params).query(LatePaymentIncident.class).list();
        long count = jdbc.sql(COUNT_SQL)
                .paramSource(params).query(Long.class).single();
        return new IncidentPage(items, page, size, count);
    }
}
