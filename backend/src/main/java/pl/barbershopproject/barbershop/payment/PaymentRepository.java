package pl.barbershopproject.barbershop.payment;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkPaymentData;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    @Query("""
            select p.idPayment from Payment p where p.paymentStatus = OCZEKUJE_NA_PLATNOSC
            and p.checkoutNextCheckAt <= :now order by p.checkoutNextCheckAt, p.idPayment
            """)
    List<Long> findDueCheckouts(Instant now, Pageable page);

    interface CheckoutIncident {
        Long getIdPayment();
        String getStripeCheckoutSessionId();
        Instant getCheckoutHoldUntil();
        Instant getCheckoutReviewDueAt();
        String getCheckoutReviewReason();
    }

    @Query("""
            select p.idPayment as idPayment, p.stripeCheckoutSessionId as stripeCheckoutSessionId,
                   p.checkoutHoldUntil as checkoutHoldUntil, p.checkoutReviewDueAt as checkoutReviewDueAt,
                   p.checkoutReviewReason as checkoutReviewReason
            from Payment p where p.paymentStatus = OCZEKUJE_NA_PLATNOSC and p.checkoutReviewDueAt is not null
            order by p.checkoutReviewDueAt, p.idPayment
            """)
    List<CheckoutIncident> findCheckoutIncidents(Pageable page);

    // A scalar snapshot avoids stale entities retained by Open EntityManager in View across a Stripe call.
    @Query("""
            select new pl.barbershopproject.barbershop.payment.link.PaymentLinkPaymentData(
                new pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest(
                    p.idPayment, p.paymentMethod, p.paymentStatus, p.stripeCheckoutIdempotencyKey,
                    p.amount, p.currency, coalesce(o.bookedOffer.name, g.bookedOffer.name)),
                p.stripeCheckoutSessionId, coalesce(o.orderStatus, g.orderStatus), coalesce(o.visitDate, g.visitDate),
                case when p.checkoutReviewDueAt is null then p.checkoutHoldUntil else null end)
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