package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarStreamService;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.RefundResult;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundClient;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundService;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundStatusSynchronizer;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.createOrder;

/** Compares warm Valkey reads with committed MySQL state, independently of calendar streaming. */
@RecordApplicationEvents
@TestPropertySource(properties = "application.calendar.sse.enabled=false")
class OrderCacheIntegrationTest extends BaseIntegrationTest {
    @Autowired private ApplicationEvents applicationEvents;
    @MockitoSpyBean private AppointmentCalendarStreamService calendarStream;
    @MockitoBean private EmailSenderService emailSender;
    @MockitoSpyBean private OrderRepository orders;
    @MockitoBean private StripeRefundService refunds;
    @Autowired private StripeWebhookService webhooks;
    @Autowired private StripeRefundStatusSynchronizer refundStatus;
    @Autowired private OrderService commands;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private MockMvc mvc;
    private Cache cache;
    private User customer;
    private Offer offer;
    private Long orderId;
    private Long paymentId;

    @BeforeEach
    void setUp(@Autowired CacheManager caches, @Autowired WebApplicationContext context,
               @Autowired JwtService jwt, @Autowired OfferRepository offers,
               @Autowired AppointmentCalendarStreamService stream) {
        assertThat(stream.enabled()).isFalse();
        cache = requireNonNull(caches.getCache("orders"));
        cache.invalidate();
        var admin = users.findByEmail("admin@test.com").orElseThrow();
        String bearer = "Bearer " + jwt.generateAccessToken(UserPrincipal.from(admin));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(get("/").header("Authorization", bearer)).apply(springSecurity()).build();
        customer = users.findByEmail("johndoe@example.com").orElseThrow();
        offer = offers.findAll().getFirst();
    }

    @AfterEach
    void clearCache() {
        cache.invalidate();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void checkoutWebhookRefreshesPaymentAndStatusMembership(boolean expired) throws Exception {
        warmOrder(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        webhooks.handleEvent(checkoutPayload(expired));

        OrderDTO committed = fromDatabase();
        assertThat(committed.paymentStatus()).isEqualTo(expired ? PaymentStatus.WYGASLA : PaymentStatus.OPLACONA);
        assertThat(committed.orderStatus()).isEqualTo(expired ? OrderStatus.ANULOWANE : OrderStatus.NOWE);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE id_order=?", Long.class, orderId))
                .isEqualTo(expired ? 0L : 6L);
        assertViews(committed);
    }

    @Test
    void paidWebhookCommitsWithoutLinkedCustomer() throws Exception {
        customer = null;
        assertPaidWebhookAndReplay(null);
    }

    @Test
    void paidWebhookCommitsWithoutCustomerEmail() throws Exception {
        // The user table requires a non-null email but permits blank values.
        jdbc.update("UPDATE `user` SET email = '   ' WHERE id_user = ?", customer.getIdUser());
        customer = users.findById(customer.getIdUser()).orElseThrow();
        assertPaidWebhookAndReplay(null);
    }

    @Test
    void paidWebhookConfirmsRegisteredOrderOnlyOnce() throws Exception {
        assertPaidWebhookAndReplay(customer.getEmail());
    }

    private void assertPaidWebhookAndReplay(String expectedRecipient) throws Exception {
        warmOrder(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        OrderDTO original = fromDatabase();
        String payload = checkoutPayload(false);

        webhooks.handleEvent(payload);

        assertThat(cache.get("all")).isNull();
        OrderDTO settled = fromDatabase();
        assertThat(settled.paymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(settled).usingRecursiveComparison().ignoringFields("paymentStatus").isEqualTo(original);
        LocalDateTime paidAt = paymentTimestamp();
        assertThat(paidAt).isNotNull();
        assertViews(settled);

        webhooks.handleEvent(payload);

        assertWarm();
        assertThat(fromDatabase()).isEqualTo(settled);
        assertThat(paymentTimestamp()).isEqualTo(paidAt);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE id_order=?", Long.class, orderId))
                .isEqualTo(6L);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_logs WHERE action='PAYMENT_CAPTURE_REQUIRES_REVIEW'
                AND entity_type='ORDER' AND entity_id=?
                """, Long.class, orderId.toString())).isZero();
        verify(calendarStream).changed(any(AppointmentCalendarChangedEvent.class));

        var confirmations = applicationEvents.stream(OrderCreatedEvent.class);
        if (expectedRecipient == null) {
            assertThat(confirmations).isEmpty();
            verifyNoInteractions(emailSender);
        } else {
            assertThat(confirmations.map(OrderCreatedEvent::email)).containsExactly(expectedRecipient);
            verify(emailSender, timeout(3000))
                    .sendHtmlEmail(eq(expectedRecipient), anyString(), anyString(), anyString());
        }
    }

    private LocalDateTime paymentTimestamp() {
        return jdbc.queryForObject("SELECT paid_at FROM payment WHERE id_payment=?", LocalDateTime.class, paymentId);
    }

    private String checkoutPayload(boolean expired) {
        return """
                {"type":"checkout.session.%s","data":{"object":{
                  "id":"cs_cache","payment_status":"%s","payment_intent":"pi_cache",
                  "amount_total":2550,"currency":"pln","payment_method_types":["card"],
                  "metadata":{"paymentId":"%d"}}}}
                """.formatted(expired ? "expired" : "completed", expired ? "unpaid" : "paid", paymentId);
    }

    @Test
    void cancellationAndLaterRefundRefreshSeparateCommittedSnapshots() throws Exception {
        warmOrder(PaymentStatus.OPLACONA);
        when(refunds.submitReservedRefund(anyLong())).thenAnswer(invocation ->
                new RefundResult(invocation.getArgument(0), "re_cache", RefundStatus.PENDING));
        mvc.perform(post("/admin/orders/{id}/cancel", orderId).param("expectedVersion", "0"))
                .andExpect(status().isAccepted());
        OrderDTO cancelled = fromDatabase();
        assertThat(cancelled.orderStatus()).isEqualTo(OrderStatus.ANULOWANE);
        assertThat(cancelled.version()).isOne();
        assertThat(cancelled.paymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertViews(cancelled);
        assertWarm();

        Long refundId = jdbc.queryForObject("SELECT id_payment_refund FROM payment_refund WHERE id_payment=?",
                Long.class, paymentId);
        refundStatus.synchronizeRefund(refundId, new StripeRefundClient.StripeRefundResponse(
                "re_cache", "succeeded", 2550, "pln", "pi_cache", null, Map.of()));
        OrderDTO refunded = fromDatabase();
        assertThat(refunded.paymentStatus()).isEqualTo(PaymentStatus.ZWROCONA);
        assertViews(refunded);
    }

    @Test
    void profileUpdateRefreshesContactInformation() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        var profile = new UserProfileUpdateRequestDTO("Anna", "Nowak", "updated@example.com");
        mvc.perform(put("/users/{id}", customer.getIdUser()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(profile))).andExpect(status().isOk());
        OrderDTO updated = fromDatabase();
        assertThat(updated.user().email()).isEqualTo(profile.email());
        assertViews(updated);
    }

    @Test
    void editingCatalogueOfferPreservesTheEntireBookedSnapshot() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        OrderDTO original = fromDatabase();

        mvc.perform(put("/offers/{id}", offer.getIdOffer()).contentType(APPLICATION_JSON).content("""
                        {"kind":"New service","cost":12.340,"durationMinutes":90,"bufferMinutes":15}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("New service"));

        assertThat(fromDatabase().offer()).isEqualTo(original.offer());
        assertViews(original);
    }

    @Test
    void deletingCatalogueOfferDropsOnlyTheLinkToTheSnapshot() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        mvc.perform(delete("/offers/{id}", offer.getIdOffer())).andExpect(status().isNoContent());
        OrderDTO historical = fromDatabase();
        assertThat(historical.offer().idOffer()).isNull();
        assertThat(historical.offer().kind()).isEqualTo(offer.getKind());
        assertThat(historical.offer().cost()).isEqualByComparingTo(offer.getCost());
        assertViews(historical);
    }

    @Test
    void onlySuccessfulAccountDeletionInvalidatesOrders() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        mvc.perform(delete("/users/{id}", customer.getIdUser())).andExpect(status().isConflict());
        assertWarm();
        assertViews(fromDatabase());

        jdbc.update("""
                INSERT INTO `user`(firstname,lastname,email,password,role)
                SELECT firstname,lastname,'unused@example.com',password,role FROM `user` WHERE id_user=?
                """, customer.getIdUser());
        Long unused = users.findByEmail("unused@example.com").orElseThrow().getIdUser();
        mvc.perform(delete("/users/{id}", unused)).andExpect(status().isNoContent());
        assertThat(users.existsById(unused)).isFalse();
        assertThat(cache.get("all")).isNull();
        assertViews(fromDatabase());
    }

    @Test
    void replacingTheServiceRefreshesAllWarmOrderViews(@Autowired OfferRepository offers) throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        Offer replacement = offers.saveAndFlush(Offer.builder()
                .kind("Replacement").cost(new BigDecimal("42.00")).durationMinutes(20).bufferMinutes(5).build());
        var request = new OrderUpdatedRequestDTO(replacement.getIdOffer(), fromDatabase().visitDate(), null, 0L);

        mvc.perform(put("/orders/{id}", orderId).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(request)))
                .andExpect(status().isOk());

        OrderDTO updated = fromDatabase();
        assertThat(updated.version()).isOne();
        assertThat(updated.offer().idOffer()).isEqualTo(replacement.getIdOffer());
        assertThat(updated.offer().cost()).isEqualByComparingTo("42.00");
        assertViews(updated);
    }

    @Test
    void orderUpdateChangesVersionAndBothStatusLists() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        completeOrder();
        OrderDTO updated = fromDatabase();
        assertThat(updated.version()).isOne();
        assertThat(updated.orderStatus()).isEqualTo(OrderStatus.ZREALIZOWANE);
        assertViews(updated);
    }

    @Test
    void reschedulingRefreshesTheStartAndVersionWithoutChangingStatus() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        LocalDateTime target = fromDatabase().visitDate().plusMinutes(5);
        mvc.perform(post("/admin/appointments/order/{id}/reschedule", orderId)
                        .header("Idempotency-Key", "order-cache-move")
                        .contentType(APPLICATION_JSON).content("""
                                {"newStart":"%s:00","expectedVersion":0,"sendNotification":false}
                                """.formatted(target)))
                .andExpect(status().isOk());
        OrderDTO moved = fromDatabase();
        assertThat(moved.visitDate()).isEqualTo(target);
        assertThat(moved.orderStatus()).isEqualTo(OrderStatus.NOWE);
        assertThat(moved.version()).isOne();
        assertViews(moved);
    }

    @Test
    void rollbackDoesNotEvictCommittedViews(@Autowired TransactionTemplate transactions,
                                            @Autowired OrderQueryService queries) throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        OrderDTO original = fromDatabase();
        transactions.executeWithoutResult(transaction -> {
            commands.updateOrder(completion(original), orderId);
            assertThat(queries.getSingleOrder(orderId).orderStatus()).isEqualTo(OrderStatus.ZREALIZOWANE);
            assertWarm();
            transaction.setRollbackOnly();
        });
        assertWarm();
        assertThat(fromDatabase()).isEqualTo(original);
        assertViews(original);
    }

    @Test
    void committedProfileEventWithoutOuterTransactionInvalidatesImmediately(@Autowired ApplicationEventPublisher events)
            throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        jdbc.update("UPDATE `user` SET firstname='Anna' WHERE id_user=?", customer.getIdUser());
        events.publishEvent(new AuditEvent("admin@test.com", ActionType.USER_UPDATED, EntityType.USER,
                customer.getIdUser().toString(), null));
        assertViews(fromDatabase());
    }

    @Test
    void oldReadFinishingAfterCommitCannotRepopulateTheList() throws Exception {
        warmOrder(PaymentStatus.NIE_WYMAGANA);
        cache.evictIfPresent("all");
        var loaded = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var delegate = mockingDetails(orders).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object snapshot = delegate.answer(invocation);
            loaded.countDown();
            assertThat(resume.await(15, SECONDS)).isTrue();
            return snapshot;
        }).when(orders).findAll();

        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = worker.submit(() -> mvc.perform(get("/orders")).andExpect(status().isOk()));
            try {
                assertThat(loaded.await(15, SECONDS)).isTrue();
                completeOrder();
            } finally {
                resume.countDown();
            }
            pending.get(15, SECONDS);
        }
        assertViews(fromDatabase());
    }

    private void completeOrder() throws Exception {
        mvc.perform(put("/orders/{id}", orderId).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(completion(fromDatabase()))))
                .andExpect(status().isOk());
    }

    private OrderUpdatedRequestDTO completion(OrderDTO original) {
        return new OrderUpdatedRequestDTO(offer.getIdOffer(), original.visitDate(), OrderStatus.ZREALIZOWANE, 0L);
    }

    private void warmOrder(PaymentStatus paymentStatus) throws Exception {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        LocalDateTime start = now.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(12, 0);
        var order = createOrder(customer, offer, now, start, OrderStatus.NOWE);
        boolean online = paymentStatus != PaymentStatus.NIE_WYMAGANA;
        var payment = Payment.builder().order(order).amount(offer.getCost()).currency("PLN")
                .paymentMethod(online ? PaymentMethod.KARTA_ONLINE : PaymentMethod.GOTOWKA)
                .stripePaymentIntentId(online ? "pi_cache" : null)
                .paymentStatus(paymentStatus).createdAt(now)
                .paidAt(paymentStatus == PaymentStatus.OPLACONA ? now : null).build();
        order.setPayment(payment);
        orderId = orders.saveAndFlush(order).getIdOrder();
        paymentId = payment.getIdPayment();
        for (int minute = 0; minute < offer.getDurationMinutes() + offer.getBufferMinutes(); minute += 5) {
            jdbc.update("INSERT INTO appointment_slot(visit_date,id_order) VALUES (?,?)", start.plusMinutes(minute), orderId);
        }
        assertViews(fromDatabase());
        assertWarm();
    }

    private OrderDTO fromDatabase() {
        return OrderDTOMapper.toDTO(orders.findById(orderId).orElseThrow());
    }

    private void assertWarm() {
        for (Object key : List.of("all", orderId, "status_NOWE", "status_ZREALIZOWANE", "status_ANULOWANE")) {
            assertThat(cache.get(key)).as("Warm key %s", key).isNotNull();
        }
    }

    /** Empty status lists need invalidation as well when an order changes status. */
    private void assertViews(OrderDTO expected) {
        assertAll(
                () -> assertJson("/orders", List.of(expected)),
                () -> assertJson("/orders/" + orderId, expected),
                () -> assertJson("/orders?orderStatus=nowe", matching(expected, OrderStatus.NOWE)),
                () -> assertJson("/orders?orderStatus=ZREALIZOWANE", matching(expected, OrderStatus.ZREALIZOWANE)),
                () -> assertJson("/orders?orderStatus=ANULOWANE", matching(expected, OrderStatus.ANULOWANE)));
    }

    private List<OrderDTO> matching(OrderDTO order, OrderStatus status) {
        return order.orderStatus() == status ? List.of(order) : List.of();
    }

    private void assertJson(String path, Object expected) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(content().json(json.writeValueAsString(expected), JsonCompareMode.STRICT));
    }
}
