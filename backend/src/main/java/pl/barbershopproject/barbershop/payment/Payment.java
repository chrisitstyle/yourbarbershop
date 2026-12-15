package pl.barbershopproject.barbershop.payment;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.Order;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "payment")
public class Payment implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_payment")
    private Long idPayment;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_order", unique = true)
    private Order order;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_guest_order", unique = true)
    private GuestOrder guestOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    private PaymentStatus paymentStatus;

    @Column(name = "stripe_checkout_idempotency_key",
            unique = true,
            length = 64)
    private String stripeCheckoutIdempotencyKey;

    @Column(name = "stripe_checkout_session_id", unique = true)
    private String stripeCheckoutSessionId;

    @Column(name = "stripe_payment_intent_id")
    private String stripePaymentIntentId;

    @Column(name = "amount", nullable = false)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false)
    private String currency;

    /** Creation time in the salon's zone. Checkout expiry uses the separate absolute hold deadline. */
    @Column(name = "created_at", nullable = false)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime createdAt;

    /** Local salon time when the application recorded payment. */
    @Column(name = "paid_at")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime paidAt;

    @JsonIgnore
    @Column(name = "checkout_hold_until")
    private Instant checkoutHoldUntil;

    @JsonIgnore
    @Column(name = "checkout_attempt_started_at")
    private Instant checkoutAttemptStartedAt;

    @JsonIgnore
    @Column(name = "checkout_original_form", columnDefinition = "TEXT")
    private String checkoutOriginalForm;

    @JsonIgnore
    @Column(name = "checkout_next_check_at")
    private Instant checkoutNextCheckAt;

    @JsonIgnore
    @Column(name = "checkout_attempt_count")
    private int checkoutAttemptCount;

    @JsonIgnore
    @Column(name = "checkout_review_started_at")
    private Instant checkoutReviewStartedAt;

    @JsonIgnore
    @Column(name = "checkout_review_due_at")
    private Instant checkoutReviewDueAt;

    @JsonIgnore
    @Column(name = "checkout_review_reason")
    private String checkoutReviewReason;

    @JsonIgnore
    @Column(name = "checkout_review_resolution", length = 640)
    private String checkoutReviewResolution;

    public void bindVerifiedCheckoutSession(String sessionId) {
        if (sessionId == null || !sessionId.startsWith("cs_") || sessionId.length() <= 3
                || (stripeCheckoutSessionId != null && !sessionId.equals(stripeCheckoutSessionId))) {
            throw new IllegalArgumentException("Invalid or conflicting Checkout Session ID");
        }
        stripeCheckoutSessionId = sessionId;
    }

    public boolean isForOrder() {
        return order != null;
    }

    public boolean isForGuestOrder() {
        return guestOrder != null;
    }
}
