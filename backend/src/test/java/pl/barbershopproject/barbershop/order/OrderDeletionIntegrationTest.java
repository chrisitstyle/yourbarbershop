package pl.barbershopproject.barbershop.order;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.guestorder.GuestOrderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

class OrderDeletionIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private OrderService orderService;
    @Autowired
    private OrderQueryService orderQueryService;
    @Autowired
    private GuestOrderService guestOrderService;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private GuestOrderRepository guestOrderRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private OfferRepository offerRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private ConfigurableApplicationContext context;

    private final DeletionAuditListener auditListener = mock(DeletionAuditListener.class);

    @BeforeEach
    void observeDeletionEvents() {
        context.addApplicationListener(auditListener);
    }

    @AfterEach
    void stopObservingDeletionEvents() {
        context.removeApplicationListener(auditListener);
    }

    static class DeletionAuditListener implements ApplicationListener<PayloadApplicationEvent<AuditEvent>> {
        @Override
        public void onApplicationEvent(PayloadApplicationEvent<AuditEvent> event) {
            // Synchronous failure point before the service transaction commits.
        }
    }

    /** Checks the five-minute TTL and after-commit eviction of cached DTOs when a booking is deleted. */
    @Test
    void shouldEvictCachedOrderDetailsAndListOnDeletion(@Autowired StringRedisTemplate redis) {
        Order order = createRegisteredOrder(PaymentMethod.GOTOWKA);
        Long id = order.getIdOrder();
        var keys = List.of("v2:orders::" + id, "v2:orders::all");
        redis.delete(keys);
        try {
            var details = orderQueryService.getSingleOrder(id);
            assertEquals(List.of(details), orderQueryService.getAllOrders());
            await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                    keys.forEach(key -> assertRemainingTtl(redis, key, Duration.ofMinutes(5))));
            assertEquals(details, orderQueryService.getSingleOrder(id));
            assertEquals(List.of(details), orderQueryService.getAllOrders());

            orderService.deleteOrderById(id);
            await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertEquals(0L, redis.countExistingKeys(keys)));
        } finally {
            redis.delete(keys);
        }
    }

    @Test
    void shouldDeleteCashOrderWithPaymentReleaseSlotAndEvictOrders() {
        Order order = createRegisteredOrder(PaymentMethod.GOTOWKA);
        Cache orders = cacheManager.getCache("orders");
        assertNotNull(orders);
        orders.put("all", "cached");
        orders.put(order.getIdOrder(), "cached");

        orderService.deleteOrderById(order.getIdOrder());

        assertFalse(orderRepository.existsById(order.getIdOrder()));
        assertFalse(paymentRepository.existsById(order.getPayment().getIdPayment()));
        assertEquals(0, reservedSlots(order.getVisitDate()));
        assertNull(orders.get("all"));
        assertNull(orders.get(order.getIdOrder()));
        verify(auditListener).onApplicationEvent(
                argThat(event -> event.getPayload().action() == ActionType.ORDER_DELETED));
    }

    @Test
    void shouldDeleteGuestOrderWithPaymentAndReleaseSlotWithoutEvictingGuestOrders() {
        GuestOrder order = createGuestOrder(PaymentMethod.KARTA_NA_MIEJSCU);
        Cache orders = cacheManager.getCache("guestOrders");
        assertNotNull(orders);
        String key = "guest-deletion-test";
        orders.put(key, "cached");
        try {
            guestOrderService.deleteGuestOrderById(order.getIdGuestOrder());

            assertFalse(guestOrderRepository.existsById(order.getIdGuestOrder()));
            assertFalse(paymentRepository.existsById(order.getPayment().getIdPayment()));
            assertEquals(0, reservedSlots(order.getVisitDate()));
            assertNotNull(orders.get(key));
            verify(auditListener).onApplicationEvent(
                argThat(event -> event.getPayload().action() == ActionType.GUEST_ORDER_DELETED));
        } finally {
            orders.evict(key);
        }
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldPreserveOnlineOrderPaymentAndSlotWhenDeletionIsRejected(PaymentMethod method) {
        Order order = createRegisteredOrder(method);

        assertThrows(OrderDeletionNotAllowedException.class, () -> orderService.deleteOrderById(order.getIdOrder()));

        assertTrue(orderRepository.existsById(order.getIdOrder()));
        assertTrue(paymentRepository.existsById(order.getPayment().getIdPayment()));
        assertEquals(6, reservedSlots(order.getVisitDate()));
        verifyNoInteractions(auditListener);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldPreserveOnlineGuestOrderPaymentAndSlotWhenDeletionIsRejected(PaymentMethod method) {
        GuestOrder order = createGuestOrder(method);

        assertThrows(OrderDeletionNotAllowedException.class,
                () -> guestOrderService.deleteGuestOrderById(order.getIdGuestOrder()));

        assertTrue(guestOrderRepository.existsById(order.getIdGuestOrder()));
        assertTrue(paymentRepository.existsById(order.getPayment().getIdPayment()));
        assertEquals(6, reservedSlots(order.getVisitDate()));
        verifyNoInteractions(auditListener);
    }

    @Test
    void shouldRollBackOrderDeletionAndSlotReleaseWhenAuditFails() {
        Order order = createRegisteredOrder(PaymentMethod.GOTOWKA);

        assertRollbackOnAuditFailure(ActionType.ORDER_DELETED, order.getPayment().getIdPayment(),
                order.getVisitDate(), () -> orderService.deleteOrderById(order.getIdOrder()));

        assertTrue(orderRepository.existsById(order.getIdOrder()));
    }

    @Test
    void shouldRollBackGuestOrderDeletionAndSlotReleaseWhenAuditFails() {
        GuestOrder order = createGuestOrder(PaymentMethod.GOTOWKA);

        assertRollbackOnAuditFailure(ActionType.GUEST_ORDER_DELETED, order.getPayment().getIdPayment(),
                order.getVisitDate(), () -> guestOrderService.deleteGuestOrderById(order.getIdGuestOrder()));

        assertTrue(guestOrderRepository.existsById(order.getIdGuestOrder()));
    }

    private void assertRollbackOnAuditFailure(ActionType action, Long paymentId, LocalDateTime visitDate,
                                              Runnable deleteOrder) {
        var failure = new IllegalStateException("Audit publication failed");
        doAnswer(invocation -> {
            entityManager.flush();
            assertFalse(paymentRepository.existsById(paymentId));
            assertEquals(0, reservedSlots(visitDate));
            throw failure;
        }).when(auditListener).onApplicationEvent(
                argThat(event -> event.getPayload().action() == action));

        assertSame(failure, assertThrows(IllegalStateException.class, deleteOrder::run));
        assertTrue(paymentRepository.existsById(paymentId));
        assertEquals(6, reservedSlots(visitDate));
    }

    private Order createRegisteredOrder(PaymentMethod paymentMethod) {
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

        Payment payment = createPayment(paymentMethod);

        payment.setOrder(order);
        order.setPayment(payment);

        orderRepository.saveAndFlush(order);
        reserveSlot(order.getVisitDate(), order.getIdOrder(), null);
        return orderRepository.saveAndFlush(order);
    }

    private GuestOrder createGuestOrder(PaymentMethod paymentMethod) {
        Offer selectedOffer = getAvailableOffer();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        GuestOrder guestOrder = GuestOrder.builder()
                .firstname("Deletion")
                .lastname("Integration")
                .phonenumber("500600700")
                .email("deletion-guest@example.test")
                .offer(selectedOffer)
                .bookedOffer(BookedOffer.from(selectedOffer))
                .orderDate(now)
                .visitDate(now.plusDays(30).withSecond(0).withNano(0).withMinute(0))
                .orderStatus(OrderStatus.NOWE)
                .build();

        Payment payment = createPayment(paymentMethod);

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

    private Payment createPayment(PaymentMethod method) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        return Payment.builder()
                .paymentMethod(method)
                .paymentStatus(method.isOnlinePayment() ? PaymentStatus.OPLACONA : PaymentStatus.NIE_WYMAGANA)
                .stripePaymentIntentId(method.isOnlinePayment() ? "pi_deletion_test" : null)
                .amount(new BigDecimal("80.00"))
                .currency("PLN")
                .createdAt(now)
                .paidAt(method.isOnlinePayment() ? now : null)
                .build();
    }

    private Offer getAvailableOffer() {
        return offerRepository.findAll().stream().findFirst().orElseThrow();
    }
}
