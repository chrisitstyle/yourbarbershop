package pl.barbershopproject.barbershop.integration.order;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.AdminCancellationResult;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderCancellationService;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefund;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.payment.refund.RefundResult;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundService;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

class OrderCancellationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private OrderCancellationService orderCancellationService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private GuestOrderRepository guestOrderRepository;

    @Autowired
    private PaymentRefundRepository paymentRefundRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private UserRepository userRepository;

    @MockitoBean
    private StripeRefundService stripeRefundService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CacheManager cacheManager;

    @MockitoBean
    private CancellationAuditListener cancellationAuditListener;

    static class CancellationAuditListener {
        @EventListener
        public void onOrderUpdate(AuditEvent event) {
            // Synchronous failure point after the status change and before commit.
        }
    }

    @Test
    void shouldCancelUnpaidCashOrderWithoutStripeRefund() {
        Order order = createRegisteredOrder(PaymentMethod.GOTOWKA, PaymentStatus.NIE_WYMAGANA);
        Cache orders = cacheManager.getCache("orders");
        assertNotNull(orders);
        orders.put("all", "cached");
        orders.put(order.getIdOrder(), "cached");
        assertNotNull(orders.get("all"));
        assertNotNull(orders.get(order.getIdOrder()));

        AdminCancellationResult result = orderCancellationService.cancelRegisteredOrder(
                        order.getIdOrder(), 0L);

        Order cancelledOrder = orderRepository
                .findById(order.getIdOrder())
                .orElseThrow();

        assertEquals(OrderStatus.ANULOWANE, result.orderStatus());
        assertEquals(OrderStatus.ANULOWANE, cancelledOrder.getOrderStatus());

        assertNull(result.refundResult());
        assertTrue(paymentRefundRepository.findAll().isEmpty());

        assertNotNull(cancelledOrder.getPayment());
        assertEquals(0, reservedSlots(order.getVisitDate()));
        assertNull(orders.get("all"));
        assertNull(orders.get(order.getIdOrder()));
        verifyNoInteractions(stripeRefundService);
    }

    @Test
    void shouldCancelUnpaidGuestOrderWithoutRefundOrCacheEviction() {
        GuestOrder guestOrder = createGuestOrder(PaymentMethod.KARTA_NA_MIEJSCU, PaymentStatus.NIE_WYMAGANA);
        Cache guestOrders = cacheManager.getCache("guestOrders");
        assertNotNull(guestOrders);
        String cacheKey = "guest-cancellation-test";
        guestOrders.put(cacheKey, "cached");
        try {
            AdminCancellationResult result = orderCancellationService.cancelGuestOrder(guestOrder.getIdGuestOrder(), 0L);

            assertNull(result.refundResult());
            assertEquals(OrderStatus.ANULOWANE,
                    guestOrderRepository.findById(guestOrder.getIdGuestOrder()).orElseThrow().getOrderStatus());
            assertEquals(0, reservedSlots(guestOrder.getVisitDate()));
            assertTrue(paymentRefundRepository.findAll().isEmpty());
            assertNotNull(guestOrders.get(cacheKey));
            verifyNoInteractions(stripeRefundService);
        } finally {
            guestOrders.evict(cacheKey);
        }
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldCancelPaidOrderAndReserveFullStripeRefund(PaymentMethod method) {
        Order order = createRegisteredOrder(method, PaymentStatus.OPLACONA);

        stubPendingRefund();

        AdminCancellationResult result = orderCancellationService.cancelRegisteredOrder(
                        order.getIdOrder(), 0L);

        Order cancelledOrder = orderRepository
                .findById(order.getIdOrder())
                .orElseThrow();

        List<PaymentRefund> refunds = getRefundsForPayment(order.getPayment().getIdPayment());

        assertEquals(OrderStatus.ANULOWANE, cancelledOrder.getOrderStatus());
        assertEquals(RefundStatus.PENDING, result.refundResult().refundStatus());
        assertEquals(0, reservedSlots(order.getVisitDate()));

        assertEquals(1, refunds.size());

        PaymentRefund savedRefund = refunds.getFirst();

        assertEquals(
                0,
                order.getPayment().getAmount()
                        .compareTo(savedRefund.getAmount()));

        assertEquals(PaymentStatus.OPLACONA,
                cancelledOrder.getPayment().getPaymentStatus());

        verify(stripeRefundService).submitReservedRefund(savedRefund.getIdPaymentRefund());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldCancelPaidGuestOrderAndReserveFullStripeRefund(PaymentMethod method) {
        GuestOrder guestOrder = createGuestOrder(method, PaymentStatus.OPLACONA);

        stubPendingRefund();

        AdminCancellationResult result = orderCancellationService.cancelGuestOrder(
                        guestOrder.getIdGuestOrder(), 0L);

        GuestOrder cancelledGuestOrder = guestOrderRepository
                .findById(guestOrder.getIdGuestOrder())
                .orElseThrow();

        List<PaymentRefund> refunds = getRefundsForPayment(guestOrder.getPayment().getIdPayment());

        assertEquals(OrderStatus.ANULOWANE, cancelledGuestOrder.getOrderStatus());
        assertEquals(0, reservedSlots(guestOrder.getVisitDate()));

        assertEquals(1, refunds.size());
        assertEquals(RefundStatus.PENDING, result.refundResult().refundStatus());

        verify(stripeRefundService).submitReservedRefund(refunds.getFirst().getIdPaymentRefund());
    }

    @Test
    void shouldRejectCancellationWhenOnlinePaymentIsPending() {
        Order order = createRegisteredOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OCZEKUJE_NA_PLATNOSC);

        long orderId = order.getIdOrder();

        assertThrows(OrderStatusChangeNotAllowedException.class,
                () -> orderCancellationService.cancelRegisteredOrder(orderId, 0L));

        Order unchangedOrder = orderRepository
                .findById(order.getIdOrder())
                .orElseThrow();

        assertEquals(OrderStatus.NOWE, unchangedOrder.getOrderStatus());
        assertTrue(paymentRefundRepository.findAll().isEmpty());

        verifyNoInteractions(stripeRefundService);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldPreventDuplicateCancellationAndRefund(PaymentMethod method) {
        Order order = createRegisteredOrder(method, PaymentStatus.OPLACONA);

        stubPendingRefund();

        orderCancellationService.cancelRegisteredOrder(order.getIdOrder(), 0L);

        long orderId = order.getIdOrder();
        assertThrows(OrderStatusChangeNotAllowedException.class,
                () -> orderCancellationService.cancelRegisteredOrder(orderId, 0L));

        List<PaymentRefund> refunds = getRefundsForPayment(order.getPayment().getIdPayment());

        assertEquals(1, refunds.size());

        verify(stripeRefundService, times(1))
                .submitReservedRefund(anyLong());
    }

    @Test
    void shouldPreserveCancellationWhenStripeSubmissionFails() {
        Order order = createRegisteredOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);

        RefundReconciliationRequiredException failure = new RefundReconciliationRequiredException(
                new IllegalStateException("Stripe is unavailable"));
        when(stripeRefundService.submitReservedRefund(anyLong())).thenThrow(failure);

        long orderId = order.getIdOrder();

        assertSame(failure, assertThrows(RefundReconciliationRequiredException.class,
                () -> orderCancellationService.cancelRegisteredOrder(orderId, 0L)));

        Order cancelledOrder = orderRepository
                .findById(orderId)
                .orElseThrow();

        List<PaymentRefund> refunds = getRefundsForPayment(order.getPayment().getIdPayment());

        assertEquals(OrderStatus.ANULOWANE, cancelledOrder.getOrderStatus());
        assertEquals(1, refunds.size());

        // StripeRefundService is mocked, so submission status is unchanged.
        assertEquals(RefundStatus.REQUESTED, refunds.getFirst().getRefundStatus());
    }

    @Test
    void shouldRollBackRegisteredOrderRefundAndSlotReleaseWhenAuditPublicationFails() {
        Order order = createRegisteredOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);
        Long orderId = order.getIdOrder();

        assertRollbackOnAuditFailure(ActionType.ORDER_UPDATED, order.getPayment().getIdPayment(),
                order.getVisitDate(), () -> orderCancellationService.cancelRegisteredOrder(orderId, 0L));

        assertEquals(OrderStatus.NOWE, orderRepository.findById(orderId).orElseThrow().getOrderStatus());
    }

    @Test
    void shouldRollBackGuestOrderRefundAndSlotReleaseWhenAuditPublicationFails() {
        GuestOrder guestOrder = createGuestOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);
        Long guestOrderId = guestOrder.getIdGuestOrder();

        assertRollbackOnAuditFailure(ActionType.GUEST_ORDER_UPDATED, guestOrder.getPayment().getIdPayment(),
                guestOrder.getVisitDate(), () -> orderCancellationService.cancelGuestOrder(guestOrderId, 0L));

        assertEquals(OrderStatus.NOWE, guestOrderRepository.findById(guestOrderId).orElseThrow().getOrderStatus());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void databaseDeadlockRetrySubmitsExactlyOneRefundAfterCommit(boolean registered) {
        Order order=registered ? createRegisteredOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA) : null;
        GuestOrder guest=registered ? null : createGuestOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);
        long paymentId=registered ? order.getPayment().getIdPayment() : guest.getPayment().getIdPayment();
        LocalDateTime visit=registered ? order.getVisitDate() : guest.getVisitDate();
        ActionType action=registered ? ActionType.ORDER_UPDATED : ActionType.GUEST_ORDER_UPDATED;
        var attempts=new AtomicInteger();
        doAnswer(invocation -> {
            entityManager.flush();
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(1, getRefundsForPayment(paymentId).size());
            assertEquals(0, reservedSlots(visit));
            verifyNoInteractions(stripeRefundService);
            if (attempts.incrementAndGet()==1) {
                throw new CannotAcquireLockException("database victim before refund",
                        new SQLException("deadlock victim", "40001", 1213));
            }
            return null;
        }).when(cancellationAuditListener).onOrderUpdate(argThat(event -> event.action()==action));
        when(stripeRefundService.submitReservedRefund(anyLong())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(2, attempts.get());
            assertEquals(1, getRefundsForPayment(paymentId).size());
            return new RefundResult(invocation.getArgument(0, Long.class), "re_test_once", RefundStatus.PENDING);
        });
        AdminCancellationResult result=registered ? orderCancellationService.cancelRegisteredOrder(order.getIdOrder(), 0L)
                : orderCancellationService.cancelGuestOrder(guest.getIdGuestOrder(), 0L);
        assertEquals(2, attempts.get());
        var refunds=getRefundsForPayment(paymentId);
        assertEquals(1, refunds.size());
        assertEquals(refunds.getFirst().getIdPaymentRefund(), result.refundResult().refundId());
        assertEquals(OrderStatus.ANULOWANE, registered ? orderRepository.findById(order.getIdOrder()).orElseThrow().getOrderStatus()
                : guestOrderRepository.findById(guest.getIdGuestOrder()).orElseThrow().getOrderStatus());
        assertEquals(0, reservedSlots(visit));
        verify(stripeRefundService, times(1)).submitReservedRefund(refunds.getFirst().getIdPaymentRefund());
        verifyNoMoreInteractions(stripeRefundService);
    }

    private void assertRollbackOnAuditFailure(ActionType action, Long paymentId, LocalDateTime visitDate,
                                              Supplier<AdminCancellationResult> cancel) {
        IllegalStateException failure = new IllegalStateException("Audit publication failed");
        doAnswer(invocation -> {
            entityManager.flush();
            assertEquals(1, getRefundsForPayment(paymentId).size());
            assertEquals(0, reservedSlots(visitDate));
            throw failure;
        }).when(cancellationAuditListener).onOrderUpdate(argThat(event -> event.action() == action));

        assertSame(failure, assertThrows(IllegalStateException.class, cancel::get));

        assertTrue(getRefundsForPayment(paymentId).isEmpty());
        assertEquals(6, reservedSlots(visitDate));
        verifyNoInteractions(stripeRefundService);
    }

    @Test
    @Timeout(30)
    void shouldAllowOnlyOneCancellationWhenRequestsAreConcurrent() throws Exception {
        Order order = createRegisteredOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);

        assertSingleConcurrentCancellation(order.getPayment().getIdPayment(),
                () -> orderCancellationService.cancelRegisteredOrder(order.getIdOrder(), 0L));
    }

    @Test
    @Timeout(30)
    void shouldAllowOnlyOneGuestCancellationWhenRequestsAreConcurrent() throws Exception {
        GuestOrder guestOrder = createGuestOrder(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);

        assertSingleConcurrentCancellation(guestOrder.getPayment().getIdPayment(),
                () -> orderCancellationService.cancelGuestOrder(guestOrder.getIdGuestOrder(), 0L));
    }

    private void assertSingleConcurrentCancellation(Long paymentId, Supplier<AdminCancellationResult> cancel)
            throws Exception {
        stubPendingRefund();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch workersReady = new CountDownLatch(2);
        CountDownLatch startCancellation = new CountDownLatch(1);

        Callable<Object> cancellationTask = () -> {
            workersReady.countDown();

            if (!startCancellation.await(10, SECONDS)) {
                throw new IllegalStateException("Timed out waiting to start cancellation");
            }

            try {
                return cancel.get();
            } catch (OrderStatusChangeNotAllowedException exception) {
                return exception;
            }
        };

        try {
            Future<Object> firstRequest = executor.submit(cancellationTask);
            Future<Object> secondRequest = executor.submit(cancellationTask);

            assertTrue(workersReady.await(10, SECONDS));

            startCancellation.countDown();

            Object firstResult = firstRequest.get(20, SECONDS);
            Object secondResult = secondRequest.get(20, SECONDS);

            long successfulCancellations = Stream.of(firstResult, secondResult)
                            .filter(AdminCancellationResult.class::isInstance)
                            .count();

            long rejectedCancellations = Stream.of(firstResult, secondResult)
                            .filter(OrderStatusChangeNotAllowedException.class::isInstance)
                            .count();

            assertEquals(1L, successfulCancellations);
            assertEquals(1L, rejectedCancellations);

            assertEquals(
                    1,
                    getRefundsForPayment(paymentId).size());

            verify(stripeRefundService, times(1))
                    .submitReservedRefund(anyLong());

        } finally {
            startCancellation.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, SECONDS);
        }
    }

    private void stubPendingRefund() {
        when(stripeRefundService.submitReservedRefund(anyLong()))
                .thenAnswer(invocation -> new RefundResult(
                        invocation.getArgument(0, Long.class),
                        "re_test_cancellation",
                        RefundStatus.PENDING));
    }

    private Order createRegisteredOrder(
            PaymentMethod paymentMethod,
            PaymentStatus paymentStatus
    ) {
        Offer selectedOffer = getAvailableOffer();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        Order order = Order.builder()
                .user(userRepository
                        .findByEmail("johndoe@example.com")
                        .orElseThrow())
                .offer(selectedOffer)
                .bookedOffer(BookedOffer.from(selectedOffer))
                .orderDate(now)
                .visitDate(now.plusDays(30).withSecond(0).withNano(0).withMinute(0))
                .orderStatus(OrderStatus.NOWE)
                .build();

        Payment payment = createPayment(paymentMethod, paymentStatus);

        payment.setOrder(order);
        order.setPayment(payment);

        orderRepository.saveAndFlush(order);
        reserveSlot(order.getVisitDate(), order.getIdOrder(), null);
        return orderRepository.saveAndFlush(order);
    }

    private GuestOrder createGuestOrder(
            PaymentMethod paymentMethod,
            PaymentStatus paymentStatus
    ) {
        Offer selectedOffer = getAvailableOffer();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        GuestOrder guestOrder = GuestOrder.builder()
                .firstname("Refund")
                .lastname("Integration")
                .phonenumber("500600700")
                .email("refund-guest@example.test")
                .offer(selectedOffer)
                .bookedOffer(BookedOffer.from(selectedOffer))
                .orderDate(now)
                .visitDate(now.plusDays(30).withSecond(0).withNano(0).withMinute(0))
                .orderStatus(OrderStatus.NOWE)
                .build();

        Payment payment = createPayment(paymentMethod, paymentStatus);

        payment.setGuestOrder(guestOrder);
        guestOrder.setPayment(payment);

        guestOrderRepository.saveAndFlush(guestOrder);
        reserveSlot(guestOrder.getVisitDate(), null, guestOrder.getIdGuestOrder());
        return guestOrderRepository.saveAndFlush(guestOrder);
    }

    private void reserveSlot(LocalDateTime visitDate, Long orderId, Long guestId) {
        for (int n = 0; n < 30; n += 5) {
            jdbc.update("INSERT INTO appointment_slot (visit_date,id_order,id_guest_order) VALUES (?,?,?)",
                    visitDate.plusMinutes(n), orderId, guestId);
        }
        assertEquals(6, reservedSlots(visitDate));
    }

    private int reservedSlots(LocalDateTime visitDate) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE visit_date >= ? AND visit_date < ?",
                Integer.class, visitDate, visitDate.plusMinutes(30));
    }

    private Payment createPayment(
            PaymentMethod paymentMethod,
            PaymentStatus paymentStatus
    ) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        return Payment.builder()
                .paymentMethod(paymentMethod)
                .paymentStatus(paymentStatus)
                .stripePaymentIntentId(paymentMethod.isOnlinePayment()
                                ? "pi_cancellation_test"
                                : null)
                .amount(new BigDecimal("80.00"))
                .currency("PLN")
                .createdAt(now)
                .paidAt(
                        paymentStatus == PaymentStatus.OPLACONA
                                ? now
                                : null)
                .build();
    }

    private Offer getAvailableOffer() {
        return offerRepository.findAll()
                .stream()
                .findFirst()
                .orElseThrow();
    }

    private List<PaymentRefund> getRefundsForPayment(Long paymentId) {
        return paymentRefundRepository
                .findAllByPayment_IdPaymentOrderByRequestedAtDesc(paymentId);
    }
}
