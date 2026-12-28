package pl.barbershopproject.barbershop.idempotency;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Stores the state and result of an idempotent order creation request.
 *
 * <p>When the client repeats a request with the same Idempotency-Key,
 * this entity allows the application to return the original result instead
 * of creating another order, payment or Stripe Checkout Session.</p>
 *
 * <p>The request hash also prevents the same key from being reused
 * with different request data.</p>
 *
 * <p>Creation, update and completion times use the salon's local time.
 * Stripe retry windows are measured separately using instants.</p>
 */
@Entity
@Table(name = "idempotency_request")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class IdempotencyRequest {

    private static final String TIME_NULL_MESSAGE = "Czas nie może być null";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_idempotency_request")
    private Long idIdempotencyRequest;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private IdempotencyOperation operation;

    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private IdempotencyStatus status;

    @Column(name = "resource_id")
    private Long resourceId;

    @Column(name = "payment_id")
    private Long paymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 50)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 50)
    private PaymentStatus paymentStatus;

    @Column(precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(length = 3)
    private String currency;

    @Column(name = "product_name", length = 255)
    private String productName;

    @Column(name = "checkout_url", length = 2048)
    private String checkoutUrl;

    @Column(name = "created_at", nullable = false)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime updatedAt;

    @Column(name = "completed_at")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime completedAt;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "rescheduling_result")
    private String reschedulingResult;

    void completeRescheduling(String result, LocalDateTime now) {
        if (operation != IdempotencyOperation.ADMIN_APPOINTMENT_RESCHEDULING || status != IdempotencyStatus.PROCESSING) {
            throw new IllegalStateException("Invalid rescheduling operation");
        }
        reschedulingResult = Objects.requireNonNull(result);
        status = IdempotencyStatus.COMPLETED;
        updatedAt = completedAt = now;
    }

    /**
     * Creates a new idempotency record before the order creation process starts.
     */
    static IdempotencyRequest start(
            IdempotencyOperation operation,
            String idempotencyKey,
            String requestHash,
            Long ownerUserId,
            LocalDateTime now
    ) {
        Objects.requireNonNull(operation, "Operacja idempotentna nie może być null");

        Objects.requireNonNull(now, TIME_NULL_MESSAGE);

        String requiredKey = requireText(
                idempotencyKey,
                "Idempotency-Key nie może być pusty");

        if (requiredKey.length() > 255) {
            throw new IllegalArgumentException("Idempotency-Key nie może przekraczać 255 znaków");
        }

        String requiredHash = requireText(requestHash, "Hash żądania nie może być pusty");

        if (requiredHash.length() != 64) {
            throw new IllegalArgumentException("Hash żądania musi mieć 64 znaki");
        }

        IdempotencyRequest request = new IdempotencyRequest();
        request.operation = operation;
        request.idempotencyKey = requiredKey;
        request.requestHash = requiredHash;
        request.ownerUserId = ownerUserId;
        request.status = IdempotencyStatus.PROCESSING;
        request.createdAt = now;
        request.updatedAt = now;

        return request;
    }

    /**
     * Stores the order and payment result after the database transaction
     * has successfully created all required resources.
     */
    void markResourceCreated(
            Long resourceId,
            PaymentCheckoutRequest checkoutRequest,
            LocalDateTime now
    ) {
        Objects.requireNonNull(now, TIME_NULL_MESSAGE);

        if (status != IdempotencyStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Żądanie idempotentne nie znajduje się w stanie PROCESSING"
            );
        }

        Objects.requireNonNull(resourceId, "ID utworzonego zasobu nie może być null");

        Objects.requireNonNull(checkoutRequest, "PaymentCheckoutRequest nie może być null");

        this.resourceId = resourceId;
        this.paymentId = checkoutRequest.paymentId();
        this.paymentMethod = checkoutRequest.paymentMethod();
        this.paymentStatus = checkoutRequest.paymentStatus();
        this.amount = checkoutRequest.amount();
        this.currency = checkoutRequest.currency();
        this.productName = checkoutRequest.productName();
        this.status = IdempotencyStatus.RESOURCE_CREATED;
        this.updatedAt = now;
    }

    /**
     * Stores the final response after checkout processing has finished.
     *
     * <p>The checkout URL remains null for payment methods that do not
     * require Stripe Checkout.</p>
     */
    void markCompleted(String checkoutUrl, LocalDateTime now) {
        Objects.requireNonNull(now, TIME_NULL_MESSAGE);

        if (status == IdempotencyStatus.COMPLETED) {
            if (Objects.equals(this.checkoutUrl, checkoutUrl)) {
                return;
            }

            throw new IllegalStateException("Żądanie idempotentne zostało już zakończone z innym wynikiem");
        }

        if (status != IdempotencyStatus.RESOURCE_CREATED) {
            throw new IllegalStateException("Nie można zakończyć żądania przed utworzeniem zasobu");
        }

        this.checkoutUrl = checkoutUrl;
        this.status = IdempotencyStatus.COMPLETED;
        this.updatedAt = now;
        this.completedAt = now;
    }

    /**
     * Rebuilds the immutable payment data needed to resume
     * Stripe Checkout creation after an interrupted request.
     *
     * @param stripeCheckoutIdempotencyKey idempotency key stored with the payment
     * @return immutable checkout request
     */
    PaymentCheckoutRequest toCheckoutRequest(
            String stripeCheckoutIdempotencyKey
    ) {
        if (status == IdempotencyStatus.PROCESSING) {
            throw new IllegalStateException("Dane płatności nie zostały jeszcze zapisane");
        }

        return new PaymentCheckoutRequest(
                paymentId,
                paymentMethod,
                paymentStatus,
                stripeCheckoutIdempotencyKey,
                amount,
                currency,
                productName);
    }

    /**
     * Checks whether a repeated request contains the same payload
     * as the original request.
     */
    boolean hasRequestHash(String requestHash) {
        return this.requestHash.equals(requestHash);
    }

    /**
     * Checks whether the idempotency record belongs to the authenticated user.
     */
    boolean belongsTo(Long userId) {
        return Objects.equals(ownerUserId, userId);
    }

    /**
     * Indicates that the stored response can be returned without
     * executing any additional business logic.
     */
    boolean isCompleted() {
        return status == IdempotencyStatus.COMPLETED;
    }

    private static String requireText(String value, String message) {
        Objects.requireNonNull(value, message);

        if (value.isBlank()) {
            throw new IllegalArgumentException(message);
        }

        return value;
    }
}
