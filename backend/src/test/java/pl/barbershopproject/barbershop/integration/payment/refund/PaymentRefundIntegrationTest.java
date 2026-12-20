package pl.barbershopproject.barbershop.integration.payment.refund;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefund;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

class PaymentRefundIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PaymentRefundRepository paymentRefundRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private UserRepository userRepository;

    private Payment savePayment() {
        Offer selectedOffer = offerRepository.findAll()
                .stream()
                .findFirst()
                .orElseThrow();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        Order order = Order.builder()
                .user(userRepository.findByEmail("johndoe@example.com").orElseThrow())
                .offer(selectedOffer)
                .bookedOffer(BookedOffer.from(selectedOffer))
                .orderDate(now)
                .visitDate(now.plusDays(30))
                .orderStatus(OrderStatus.NOWE)
                .build();

        Payment payment = Payment.builder()
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OPLACONA)
                .stripePaymentIntentId("pi_test_" + UUID.randomUUID())
                .amount(selectedOffer.getCost())
                .currency("PLN")
                .createdAt(now)
                .paidAt(now)
                .build();

        payment.setOrder(order);
        order.setPayment(payment);

        return orderRepository.saveAndFlush(order).getPayment();
    }

    @Test
    void shouldPageIndividualRefundsSharingOnePayment() {
        Payment payment = savePayment();
        Long orderId = payment.getOrder().getIdOrder();
        PaymentRefund first = saveRefund(payment, UUID.randomUUID().toString());
        PaymentRefund second = saveRefund(payment, UUID.randomUUID().toString());
        // A count missing either predicate would include one of these two unrelated rows.
        saveRefund(savePayment(), UUID.randomUUID().toString());
        PaymentRefund pending = saveRefund(payment, UUID.randomUUID().toString());
        pending.setRefundStatus(RefundStatus.PENDING);
        paymentRefundRepository.saveAndFlush(pending);
        var page = PageRequest.of(0, 1, Sort.by("requestedAt", "idPaymentRefund").descending());

        var newest = paymentRefundRepository.findRefundHistory(RefundStatus.REQUESTED, orderId, page);
        var oldest = paymentRefundRepository.findRefundHistory(RefundStatus.REQUESTED, orderId, page.next());

        assertEquals(2, newest.getTotalElements());
        assertEquals(2, oldest.getTotalPages());
        var row = newest.getContent().getFirst();
        assertEquals(second.getIdPaymentRefund(), row.getRefundId());
        assertEquals(first.getIdPaymentRefund(), oldest.getContent().getFirst().getRefundId());
        assertEquals(payment.getIdPayment(), row.getPaymentId());
        assertEquals(orderId, row.getOrderId());
        assertNull(row.getGuestOrderId());
        assertNull(row.getCompletedAt());
        assertNull(row.getLateCaptureIncidentId());
        assertEquals(RefundStatus.REQUESTED, row.getStatus());
        assertEquals(second.getRequestedAt(), row.getRequestedAt());
        assertEquals(second.getCurrency(), row.getCurrency());
        assertEquals(0, second.getAmount().compareTo(row.getAmount()));
    }

    private PaymentRefund saveRefund(Payment payment, String idempotencyKey) {
        PaymentRefund refund = PaymentRefund.builder()
                .payment(payment)
                .idempotencyKey(idempotencyKey)
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .refundStatus(RefundStatus.REQUESTED)
                .requestedAt(clock.instant())
                .build();

        return paymentRefundRepository.saveAndFlush(refund);
    }

    @Test
    void shouldPersistRefundWithPaymentReference() {
        Payment payment = savePayment();
        String idempotencyKey = UUID.randomUUID().toString();
        PaymentRefund savedRefund = saveRefund(payment, idempotencyKey);

        PaymentRefund persistedRefund = paymentRefundRepository
                .findByIdempotencyKey(idempotencyKey)
                .orElseThrow();

        assertNotNull(savedRefund.getIdPaymentRefund());
        assertNotNull(persistedRefund.getVersion());

        assertEquals(payment.getIdPayment(),
                persistedRefund.getPayment().getIdPayment());

        assertEquals(RefundStatus.REQUESTED, persistedRefund.getRefundStatus());

        assertEquals(0, payment.getAmount().compareTo(persistedRefund.getAmount()));

        assertEquals(idempotencyKey, persistedRefund.getIdempotencyKey());

        assertNull(persistedRefund.getStripeRefundId());
        assertNull(persistedRefund.getCompletedAt());
    }
}
