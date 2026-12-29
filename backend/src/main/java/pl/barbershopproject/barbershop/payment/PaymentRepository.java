package pl.barbershopproject.barbershop.payment;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkPaymentData;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    @Query("""
            select p.idPayment from Payment p where p.paymentStatus = OCZEKUJE_NA_PLATNOSC
            and p.checkoutNextCheckAt <= :now order by p.checkoutNextCheckAt, p.idPayment
            """)
    List<Long> findDueCheckouts(Instant now, Pageable page);

    /**
     * Scalar snapshot of a reviewed payment and its linked order. The left joins retain
     * payments with missing order data. No entity is loaded during response mapping.
     */
    interface CheckoutIncidentProjection {
        Long getIdPayment();
        Long getReservationId();
        String getReservationType();
        OrderStatus getReservationStatus();
        PaymentMethod getPaymentMethod();
        PaymentStatus getPaymentStatus();
        BigDecimal getAmount();
        String getCurrency();
        Instant getDetectedAt();
        int getAttemptCount();
        String getPaymentIntentId();

        /** @return whether a pending online payment meets the wait and has no known session, intent or capture */
        boolean getAbsenceAvailable();

        /** @return whether the payment has a recorded payment timestamp */
        boolean getCaptured();

        String getStripeCheckoutSessionId();
        Instant getCheckoutHoldUntil();
        Instant getCheckoutReviewDueAt();
        String getCheckoutReviewReason();
    }

    String INCIDENT_PROJECTION = """
            select p.idPayment as idPayment, p.stripeCheckoutSessionId as stripeCheckoutSessionId,
                   p.checkoutHoldUntil as checkoutHoldUntil, p.checkoutReviewDueAt as checkoutReviewDueAt,
                   p.checkoutReviewReason as checkoutReviewReason, p.checkoutReviewStartedAt as detectedAt,
                   p.checkoutAttemptCount as attemptCount, p.stripePaymentIntentId as paymentIntentId,
                   coalesce(o.idOrder, g.idGuestOrder) as reservationId,
                   case when o.idOrder is null then 'GUEST_ORDER' else 'ORDER' end as reservationType,
                   coalesce(o.orderStatus, g.orderStatus) as reservationStatus, p.paymentStatus as paymentStatus,
                   case when p.paidAt is null then false else true end as captured,
                   p.amount as amount, p.currency as currency, p.paymentMethod as paymentMethod,
                   case when p.checkoutAttemptStartedAt <= :absenceCutoff and p.paidAt is null
                       and p.paymentStatus = OCZEKUJE_NA_PLATNOSC and p.paymentMethod in (KARTA_ONLINE, BLIK_ONLINE)
                       and p.stripeCheckoutSessionId is null and p.stripePaymentIntentId is null
                       then true else false end as absenceAvailable
            from Payment p left join p.order o left join p.guestOrder g where p.checkoutReviewDueAt is not null
            """;

    /**
     * @param reservationId optional identifier matched against either order source
     * @param method optional payment method
     * @param absenceCutoff inclusive latest attempt start for manual absence confirmation
     * @param page page and size for this query
     * @return pending incidents ordered by intervention deadline, with payment ID breaking ties
     */
    @Query(INCIDENT_PROJECTION + """
            and p.paymentStatus = OCZEKUJE_NA_PLATNOSC
            and (:reservationId is null or coalesce(o.idOrder, g.idGuestOrder) = :reservationId)
            and (:method is null or p.paymentMethod = :method)
            order by p.checkoutReviewDueAt, p.idPayment
            """)
    Page<CheckoutIncidentProjection> findCheckoutIncidents(
            Long reservationId, PaymentMethod method, Instant absenceCutoff, Pageable page);

    /**
     * @param paymentId payment identifier
     * @param absenceCutoff inclusive latest attempt start for manual absence confirmation
     * @return a previously escalated payment regardless of its current status, if found
     */
    @Query(INCIDENT_PROJECTION + " and p.idPayment = :paymentId")
    Optional<CheckoutIncidentProjection> findCheckoutIncident(long paymentId, Instant absenceCutoff);

    // A scalar snapshot avoids stale entities retained by Open EntityManager in View across a Stripe call.
    @Query("""
            select new pl.barbershopproject.barbershop.payment.link.PaymentLinkPaymentData(
                new pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest(
                    p.idPayment, p.paymentMethod, p.paymentStatus, p.stripeCheckoutIdempotencyKey,
                    p.amount, p.currency, coalesce(o.bookedOffer.name, g.bookedOffer.name)),
                p.stripeCheckoutSessionId, coalesce(o.orderStatus, g.orderStatus), coalesce(o.visitDate, g.visitDate),
                p.checkoutHoldUntil, p.checkoutReviewDueAt)
            from Payment p left join p.order o left join p.guestOrder g where p.idPayment = :paymentId
            """)
    Optional<PaymentLinkPaymentData> findPaymentLinkSnapshot(long paymentId);

    // Take the payment lock before locking an existing reservation or changing its slot.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Payment> findForUpdateByOrder_IdOrder(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Payment> findForUpdateByGuestOrder_IdGuestOrder(Long guestOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Payment> findByStripeCheckoutSessionId(String stripeCheckoutSessionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Payment> findByStripePaymentIntentId(String stripePaymentIntentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Payment> findForUpdateByIdPayment(Long paymentId);
}
