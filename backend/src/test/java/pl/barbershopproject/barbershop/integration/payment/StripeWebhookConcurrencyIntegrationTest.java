package pl.barbershopproject.barbershop.integration.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.event.TransactionalEventListener;
import pl.barbershopproject.barbershop.guestorder.GuestOrderService;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.order.exception.OrderModificationNotAllowedException;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService;

import java.time.LocalDateTime;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Import(StripeWebhookConcurrencyIntegrationTest.NotificationConfig.class)
class StripeWebhookConcurrencyIntegrationTest extends BaseIntegrationTest {

    private static final String COMPLETED = """
                {"type":"checkout.session.completed","data":{"object":{
                  "id":"cs_concurrent","payment_intent":"pi_concurrent","payment_status":"paid",
                  "amount_total":12000,"currency":"pln","payment_method_types":["blik"],"metadata":{"paymentId":"900001"}}}}
                """;
    private static final String SUCCEEDED = """
                {"type":"payment_intent.succeeded","data":{"object":{
                  "id":"pi_concurrent","status":"succeeded","amount_received":12000,
                  "currency":"pln","payment_method_types":["blik"],"metadata":{"paymentId":"900001"}}}}
                """;

    @Autowired private StripeWebhookService webhookService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private Confirmations confirmations;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private GuestOrderService guestOrderService;

    @BeforeEach
    void setUpBlikPayment() {
        jdbc.update("UPDATE payment SET payment_method='BLIK_ONLINE' WHERE id_payment=900001");
        confirmations.events.clear();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    @Sql("/sql/payment/checkout-session-propagation-setup.sql")
    void guestWithoutEmailSettlesOnceWithoutConfirmation(String email) {
        jdbc.update("UPDATE guest_order SET email=? WHERE id_guest_order=900001", email);

        webhookService.handleEvent(COMPLETED);
        var settled = paymentRepository.findById(900001L).orElseThrow();
        assertThat(settled.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(settled.getPaidAt()).isNotNull();

        webhookService.handleEvent(COMPLETED);

        assertThat(paymentRepository.findById(900001L).orElseThrow().getPaidAt()).isEqualTo(settled.getPaidAt());
        assertThat(jdbc.queryForObject("SELECT order_status FROM guest_order WHERE id_guest_order=900001",
                String.class)).isEqualTo("NOWE");
        assertThat(confirmations.events).isEmpty();
    }

    @Test
    @Sql("/sql/payment/checkout-session-propagation-setup.sql")
    @Timeout(30)
    void concurrentCheckoutAndIntentEventsConfirmTheGuestReservationOnce() throws Exception {
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var checkout = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                webhookService.handleEvent(COMPLETED);
                return null;
            });
            var intent = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                webhookService.handleEvent(SUCCEEDED);
                return null;
            });
            checkout.get(15, TimeUnit.SECONDS);
            intent.get(15, TimeUnit.SECONDS);
        }

        var payment = paymentRepository.findById(900001L).orElseThrow();
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(payment.getStripeCheckoutSessionId()).isEqualTo("cs_concurrent");
        assertThat(payment.getStripePaymentIntentId()).isEqualTo("pi_concurrent");
        assertThat(confirmations.events).singleElement().satisfies(event -> {
            assertThat(event.email()).isEqualTo("transaction-test@example.com");
            assertThat(event.paymentMethod()).isEqualTo(PaymentMethod.BLIK_ONLINE);
            assertThat(event.paymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
            assertThat(event.offerCost()).isEqualByComparingTo("120.00");
        });
    }

    @Test
    @Sql("/sql/payment/checkout-session-propagation-setup.sql")
    @Timeout(30)
    void expiryRacingWithReschedulingReleasesTheCurrentSlotAndAuditsLateCaptureOnce() throws Exception {
        Long offerId = jdbc.queryForObject("SELECT MIN(id_offer) FROM offer", Long.class);
        jdbc.update("UPDATE guest_order SET id_offer=? WHERE id_guest_order=900001", offerId);
        LocalDateTime original = LocalDateTime.of(2026, 8, 4, 12, 0);
        LocalDateTime target = original.plusHours(1);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_guest_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+5 FROM offsets WHERE n < 25)
                SELECT TIMESTAMPADD(MINUTE,n,visit_date),id_guest_order FROM guest_order CROSS JOIN offsets
                WHERE id_guest_order=900001
                """);
        var update = new GuestOrderUpdateRequestDTO("Transaction", "Test", "123456789",
                "transaction-test@example.com", offerId, target, OrderStatus.NOWE, 0L);
        String expired = COMPLETED.replace("session.completed", "session.expired").replace("\"paid\"", "\"unpaid\"");
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var move = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    guestOrderService.updateGuestOrder(update, 900001L);
                } catch (pl.barbershopproject.barbershop.appointment.ReschedulingPolicy.Conflict conflict) {
                    assertThat(conflict.getMessage()).isIn("APPOINTMENT_STALE", "PAYMENT_NOT_ELIGIBLE",
                            "APPOINTMENT_NOT_FUTURE_OR_PLANNED");
                } catch (OrderModificationNotAllowedException ignored) {
                    // Expiry acquired the payment lock first.
                }
                return null;
            });
            var expire = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                webhookService.handleEvent(expired);
                return null;
            });
            move.get(15, TimeUnit.SECONDS);
            expire.get(15, TimeUnit.SECONDS);
        }

        webhookService.handleEvent(SUCCEEDED);
        webhookService.handleEvent(COMPLETED);
        var payment = paymentRepository.findById(900001L).orElseThrow();
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(payment.getStripePaymentIntentId()).isEqualTo("pi_concurrent");
        assertThat(payment.getPaidAt()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT version FROM guest_order WHERE id_guest_order=900001",
                Long.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT order_status FROM guest_order WHERE id_guest_order=900001",
                String.class)).isEqualTo("ANULOWANE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE id_guest_order=900001",
                Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(details,'$.paymentIntentId')) FROM audit_logs
                WHERE action='PAYMENT_CAPTURE_REQUIRES_REVIEW' AND entity_type='GUEST_ORDER' AND entity_id='900001'
                """, String.class)).containsExactly("pi_concurrent");
        assertThat(confirmations.events).isEmpty();
    }

    @TestConfiguration
    static class NotificationConfig {
        @Bean
        Confirmations confirmations() {
            return new Confirmations();
        }
    }

    static class Confirmations {
        final ConcurrentLinkedQueue<OrderCreatedEvent> events = new ConcurrentLinkedQueue<>();

        @TransactionalEventListener
        void onConfirmation(OrderCreatedEvent event) {
            events.add(event);
        }
    }
}
