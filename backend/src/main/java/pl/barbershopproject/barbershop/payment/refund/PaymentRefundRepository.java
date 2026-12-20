package pl.barbershopproject.barbershop.payment.refund;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Repository for managing payment refunds and retrieving refund records.
 */
public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long>,
        JpaSpecificationExecutor<PaymentRefund> {

    @Query(value = """
            SELECT p.id_payment FROM payment p WHERE p.id_payment =
            (SELECT r.id_payment FROM payment_refund r WHERE r.id_payment_refund=:refundId) FOR UPDATE
            """, nativeQuery = true)
    Long lockPaymentForRefund(Long refundId);

    Optional<PaymentRefund> findByStripeRefundId(String stripeRefundId);

    Optional<PaymentRefund> findByIdempotencyKey(String idempotencyKey);

    List<PaymentRefund> findAllByPayment_IdPaymentOrderByRequestedAtDesc(Long paymentId);

    boolean existsByPayment_IdPayment(Long paymentId);

    /**
     * Loads a refund using a pessimistic lock during status updates.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentRefund> findForUpdateByIdPaymentRefund(Long refundId);

    /** Scalar history fields, including the two mutually exclusive reservation foreign keys. */
    interface RefundHistoryRow {
        Long getRefundId();
        Long getPaymentId();
        Long getOrderId();
        Long getGuestOrderId();
        BigDecimal getAmount();
        String getCurrency();
        RefundStatus getStatus();
        Instant getRequestedAt();
        Instant getCompletedAt();
        Long getLateCaptureIncidentId();
    }

    String HISTORY_FROM_AND_WHERE = """
            from PaymentRefund r
            join r.payment p
            left join p.order o
            left join p.guestOrder g
            where (:refundStatus is null or r.refundStatus = :refundStatus)
              and (:reservationId is null or o.idOrder = :reservationId or g.idGuestOrder = :reservationId)
            """;

    /**
     * Reads one row per refund without materializing reservations and their inverse payment associations.
     * Left joins preserve either reservation type and expose both ID sequences. The page and its optional count
     * share the filters, while the caller supplies the stable sort and page bounds.
     */
    @Query(value = """
            select r.idPaymentRefund as refundId, p.idPayment as paymentId,
                   o.idOrder as orderId, g.idGuestOrder as guestOrderId,
                   r.amount as amount, r.currency as currency, r.refundStatus as status,
                   r.requestedAt as requestedAt, r.completedAt as completedAt,
                   r.lateCaptureId as lateCaptureIncidentId
            """ + HISTORY_FROM_AND_WHERE,
            countQuery = "select count(r) " + HISTORY_FROM_AND_WHERE)
    Page<RefundHistoryRow> findRefundHistory(RefundStatus refundStatus, Long reservationId, Pageable pageable);

    /**
     * Counts refunds matching the specified lifecycle statuses.
     */
    long countByRefundStatusIn(Collection<RefundStatus> refundStatuses);

    /**
     * Retrieves refund candidates for background reconciliation.
     */
    List<PaymentRefund>
    findByRefundStatusInAndRequestedAtBeforeAndIdPaymentRefundGreaterThanOrderByIdPaymentRefundAsc(
            Collection<RefundStatus> refundStatuses,
            Instant requestedBefore,
            Long lastProcessedRefundId,
            Pageable pageable
    );

}
