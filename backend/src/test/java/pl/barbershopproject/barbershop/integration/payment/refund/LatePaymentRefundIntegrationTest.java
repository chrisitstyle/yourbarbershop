package pl.barbershopproject.barbershop.integration.payment.refund;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.refund.*;
import pl.barbershopproject.barbershop.payment.refund.event.RefundSucceededEvent;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentRefundConflictException;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Import(LatePaymentRefundIntegrationTest.EventConfig.class)
@Sql("/sql/payment/checkout-session-propagation-setup.sql")
class LatePaymentRefundIntegrationTest extends BaseIntegrationTest {
    private static final String BASE = "/admin/payment-incidents/late-payments";
    private static final String PI = "/v1/payment_intents/pi_capture";
    private static final String REFUNDS = "/v1/refunds";
    private static final WireMockServer stripe = new WireMockServer(options().dynamicPort());
    static { stripe.start(); }
    @AfterAll static void stopStripe() { stripe.stop(); }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry props) {
        props.add("stripe.api-base-url", stripe::baseUrl);
        props.add("springdoc.api-docs.enabled", () -> true);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private LatePaymentRefundService service;
    @Autowired private LatePaymentIncidentQuery incidents;
    @Autowired private LateRefundTransaction transactions;
    @Autowired private LateCaptureVerifier verifier;
    @Autowired private RefundTransactionService refundTransactions;
    @Autowired private StripeRefundService submissions;
    @Autowired private StripeRefundClient refundClient;
    @Autowired private StripeWebhookService webhook;
    @Autowired private StripeRefundWebhookHandler refundWebhook;
    @Autowired private RefundReconciliationService reconciliation;
    @Autowired private CheckoutAttemptStore checkoutAttempts;
    @Autowired private tools.jackson.databind.ObjectMapper json;
    @Autowired private Events events;
    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        stripe.resetAll();
        events.refunds.clear();
        events.orders.clear();
        jdbc.update("UPDATE payment SET payment_status='WYGASLA' WHERE id_payment=900001");
        jdbc.update("UPDATE guest_order SET order_status='ANULOWANE' WHERE id_guest_order=900001");
    }

    private long capture(String type, boolean registered) {
        if (registered) {
            jdbc.update("""
                INSERT INTO user_order(id_order,id_user,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                SELECT id_guest_order,(SELECT MIN(id_user) FROM user),order_date,visit_date,booked_offer_name,
                       booked_offer_price,order_status FROM guest_order WHERE id_guest_order=900001
                """);
            jdbc.update("UPDATE payment SET id_order=900001,id_guest_order=NULL WHERE id_payment=900001");
        }
        jdbc.update("UPDATE payment SET payment_method=? WHERE id_payment=900001", type.equals("blik")?"BLIK_ONLINE":"KARTA_ONLINE");
        webhook.handleEvent("""
                {"type":"payment_intent.succeeded","data":{"object":{"id":"pi_capture","status":"succeeded",
                "amount_received":12000,"currency":"pln","payment_method_types":["%s"],"metadata":{"paymentId":"900001"}}}}
                """.formatted(type));
        return jdbc.queryForObject("SELECT id FROM audit_logs WHERE action='PAYMENT_CAPTURE_REQUIRES_REVIEW'", Long.class);
    }

    private String intent(String type, int refunded) {
        return """
                {"object":"payment_intent","id":"pi_capture","status":"succeeded","amount":12000,"amount_received":12000,
                 "currency":"pln","metadata":{"paymentId":"900001"},"payment_method_types":["%s"],
                 "latest_charge":{"created":1760000000,"object":"charge","id":"ch_capture","payment_intent":"pi_capture","status":"succeeded",
                 "currency":"pln","paid":true,"captured":true,"disputed":false,"amount":12000,"amount_captured":12000,
                 "amount_refunded":%d,"refunded":%s,"payment_method_details":{"type":"%s"}}}
                """.formatted(type, refunded, refunded == 12000, type);
    }

    private String refund(String status, int amount) {
        return """
                {"id":"re_capture","amount":%d,"currency":"pln","payment_intent":"pi_capture","charge":"ch_capture",
                 "metadata":{},"status":"%s"}
                """.formatted(amount, status);
    }

    private void remote(String pi, String refunds) {
        stripe.stubFor(get(urlPathEqualTo(PI)).withQueryParam("expand[]", equalTo("latest_charge")).willReturn(okJson(pi)));
        stripe.stubFor(get(urlPathEqualTo(REFUNDS)).withQueryParam("payment_intent", equalTo("pi_capture"))
                .willReturn(okJson("{\"data\":["+refunds+"],\"has_more\":false}")));
    }

    @ParameterizedTest
    @CsvSource({"blik,true", "blik,false", "card,true", "card,false"})
    void administratorRefundsVerifiedCaptureAndWebhookConfirmsOnce(String type, boolean registered) throws Exception {
        long id = capture(type, registered);
        jdbc.update("""
                INSERT INTO guest_order(firstname,lastname,phonenumber,email,booked_offer_name,booked_offer_price,
                   order_date,visit_date,order_status) SELECT firstname,lastname,phonenumber,email,booked_offer_name,
                   booked_offer_price,order_date,visit_date,'NOWE' FROM guest_order WHERE id_guest_order=900001
                """);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_guest_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+5 FROM offsets WHERE n < 25)
                SELECT TIMESTAMPADD(MINUTE,n,visit_date),id_guest_order FROM guest_order CROSS JOIN offsets
                WHERE id_guest_order=900001
                """);
        assertThat(incidents.get(id).isRefundAvailable()).isTrue();
        remote(intent(type, 0), "");
        stripe.stubFor(post(urlEqualTo(REFUNDS)).willReturn(okJson(refund("pending", 12000))));
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {gate.await();return service.refund(id, "admin-a");});
            var b = pool.submit(() -> {gate.await();return service.refund(id, "admin-b");});
            assertThat(a.get(20, TimeUnit.SECONDS).refundId()).isEqualTo(b.get(20, TimeUnit.SECONDS).refundId());
        }
        var pending = incidents.get(id);
        assertThat(pending.refundStatus()).isEqualTo(RefundStatus.PENDING);
        assertThat(pending.paymentStatus().name()).isEqualTo("WYGASLA");
        assertThat(events.refunds).isEmpty();
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)).withFormParam("payment_intent", equalTo("pi_capture"))
                .withFormParam("amount", equalTo("12000")).withFormParam("metadata[payment_refund_id]", equalTo(pending.refundId().toString()))
                .withHeader("Idempotency-Key", matching(".+")));
        stripe.stubFor(get(urlEqualTo(REFUNDS+"/re_capture")).willReturn(okJson(refund("succeeded", 12000))));
        String payload="{\"type\":\"refund.updated\",\"data\":{\"object\":{\"id\":\"re_capture\"}}}";
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(()->refundWebhook.handleVerifiedRefundEvent(payload));
            var b = pool.submit(()->reconciliation.reconcileRefund(pending.refundId()));
            a.get(20, TimeUnit.SECONDS); b.get(20, TimeUnit.SECONDS);
        }
        refundWebhook.handleVerifiedRefundEvent(payload);
        var done = service.refund(id, "admin-b");
        assertThat(done.handlingStatus()).isEqualTo(LatePaymentIncident.HandlingStatus.RESOLVED);
        assertThat(done.paymentStatus().name()).isEqualTo("ZWROCONA");
        assertThat(done.reservationStatus().name()).isEqualTo("ANULOWANE");
        assertThat(events.refunds).singleElement().satisfies(e -> {
            assertThat(e.lateCapture()).isTrue();
            assertThat(e.reservationId()).isEqualTo(900001L);
        });
        assertThat(events.orders).isEmpty();
        assertThat(count("appointment_slot")).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guest_order WHERE order_status='NOWE'", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action='LATE_REFUND_REQUESTED'", Integer.class)).isOne();
        assertThat(count("payment_refund")).isOne();
    }

    @ParameterizedTest
    @CsvSource({"succeeded,RESOLVED", "pending,PROCESSING", "requires_action,NEEDS_REVIEW"})
    void importsFullDashboardRefundWithoutPost(String status, String expected) {
        long id = capture("blik", false);
        remote(intent("blik", 12000), refund(status, 12000));
        assertThat(service.refund(id, "operator").handlingStatus().name()).isEqualTo(expected);
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
        assertThat(count("appointment_slot")).isZero();
        assertThat(events.refunds).hasSize(status.equals("succeeded")?1:0);
    }

    @ParameterizedTest
    @CsvSource({"'\"amount_received\":12000','\"amount_received\":900'", "'\"currency\":\"pln\"','\"currency\":\"eur\"'",
                "'\"pi_capture\"','\"pi_another\"'", "'\"type\":\"blik\"','\"type\":\"card\"'",
                "'\"status\":\"succeeded\"','\"status\":\"processing\"'", "'\"paymentId\":\"900001\"','\"paymentId\":\"9\"'",
                "'\"captured\":true','\"captured\":false'", "'\"disputed\":false','\"disputed\":true'"})
    void rejectsUnverifiedCapture(String from, String to) {
        long id = capture("blik", false);
        remote(intent("blik", 0).replace(from, to), "");
        assertThatThrownBy(() -> service.refund(id, "operator"))
                .isInstanceOf(LatePaymentRefundConflictException.class)
                .hasMessageMatching("PAYMENT_INTENT_MISMATCH|CAPTURE_MISMATCH");
        assertThat(incidents.get(id).handlingStatus().name()).isEqualTo("NEEDS_REVIEW");
        assertThat(count("payment_refund")).isZero();
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test void oldBlikChargeCanOnlyImportAnExistingVerifiedRefund() {
        long id = capture("blik", false);
        remote(intent("blik", 0).replace("1760000000", "1000"), "");
        assertThatThrownBy(() -> service.refund(id, "operator")).hasMessageContaining("BLIK_REFUND_WINDOW");
        assertThat(count("payment_refund")).isZero();
        remote(intent("blik", 12000).replace("1760000000", "1000"), refund("succeeded", 12000));
        assertThat(service.refund(id, "operator").refundStatus()).isEqualTo(RefundStatus.SUCCEEDED);
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test void externalPartialRefundKeepsIncidentOpen() {
        long id = capture("card", false);
        remote(intent("card", 500), refund("succeeded", 500));
        assertThatThrownBy(()->service.refund(id, "operator")).hasMessageContaining("PARTIAL_OR_UNVERIFIED_REFUND");
        assertThat(incidents.get(id).getUnavailableReason()).isEqualTo("PARTIAL_OR_UNVERIFIED_REFUND");
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
        assertThat(count("payment_refund")).isZero();
    }

    @Test
    void staleReconciliationFailureCannotOverwriteWebhookProgress() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        var snapshot = incidents.get(id);
        long refundId = transactions.prepare(snapshot, verifier.verify(snapshot), "admin-a");
        var claim = refundTransactions.claimRefundForSubmission(refundId).orElseThrow();
        var lookup = refundTransactions.loadRefundForReconciliation(refundId);

        String pending = refund("pending", 12000).replace("\"metadata\":{}",
                "\"metadata\":{\"payment_refund_id\":\"" + refundId + "\"}");
        stripe.stubFor(get(REFUNDS + "/re_capture").willReturn(okJson(pending)));
        refundWebhook.handleVerifiedRefundEvent("""
                {"type":"refund.updated","data":{"object":{"id":"re_capture"}}}
                """);

        // Both HTTP operations started before the authoritative webhook reached the database.
        refundTransactions.markReconciliationRequired(refundId, lookup.version());
        refundTransactions.markReconciliationRequired(refundId, claim.claimVersion());
        assertThat(incidents.get(id).refundStatus()).isEqualTo(RefundStatus.PENDING);
        assertThat(incidents.get(id).reviewReason()).isNull();
        assertThat(events.refunds).isEmpty();
    }

    @Test
    void aReservationThatNoLongerMatchesTheFullCaptureCannotSubmitOrConfirmAPartialRefund() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        var snapshot = incidents.get(id);
        long refundId = transactions.prepare(snapshot, verifier.verify(snapshot), "admin-a");
        jdbc.update("UPDATE payment_refund SET amount=5 WHERE id_payment_refund=?", refundId);
        assertThatThrownBy(() -> submissions.submitReservedRefund(refundId))
                .isInstanceOf(pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException.class);
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));

        String partial = refund("succeeded", 500).replace("\"metadata\":{}",
                "\"metadata\":{\"payment_refund_id\":\"" + refundId + "\"}");
        stripe.stubFor(get(REFUNDS + "/re_capture").willReturn(okJson(partial)));
        assertThatThrownBy(() -> refundWebhook.handleVerifiedRefundEvent("""
                {"type":"refund.updated","data":{"object":{"id":"re_capture"}}}
                """)).isInstanceOf(IllegalStateException.class);
        assertThat(incidents.get(id).paymentStatus().name()).isEqualTo("WYGASLA");
        assertThat(events.refunds).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NIEUDANA", "OCZEKUJE_NA_PLATNOSC"})
    void closedBookingCanBeRefundedAfterVerifiedLateCapture(String previousStatus) {
        jdbc.update("UPDATE payment SET payment_status=? WHERE id_payment=900001", previousStatus);
        long id = capture("card", false);
        remote(intent("card", 0), "");
        stripe.stubFor(post(REFUNDS).willReturn(okJson(refund("succeeded", 12000))));

        var result = service.refund(id, "operator");
        assertThat(result.paymentStatus().name()).isEqualTo("ZWROCONA");
        assertThat(result.reservationStatus().name()).isEqualTo("ANULOWANE");
        assertThat(events.orders).isEmpty();
        assertThat(count("appointment_slot")).isZero();
    }

    @ParameterizedTest @ValueSource(strings={"failed", "canceled", "requires_action"})
    void unsuccessfulRefundRequiresIntervention(String status) {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        stripe.stubFor(post(urlEqualTo(REFUNDS)).willReturn(okJson(refund(status, 12000))));
        assertThat(service.refund(id, "operator").handlingStatus().name()).isEqualTo("NEEDS_REVIEW");
        assertThat(service.refund(id, "operator").paymentStatus().name()).isEqualTo("WYGASLA");
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)));
        assertThat(events.refunds).isEmpty();
    }

    @Test void crashBeforeSubmissionAndLostResponseRecoverSameReservedRefund() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        var snapshot = incidents.get(id);
        long refundId = transactions.prepare(snapshot, verifier.verify(snapshot), "operator");
        stripe.stubFor(post(urlEqualTo(REFUNDS)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        assertThat(service.refund(id, "operator").refundStatus()).isEqualTo(RefundStatus.RECONCILIATION_REQUIRED);
        service.refund(id, "operator");
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)));
        remote(intent("card", 12000), refund("succeeded", 12000));
        assertThat(reconciliation.reconcileRefund(refundId).refundStatus()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(count("payment_refund")).isOne();
        assertThat(events.refunds).hasSize(1);
    }

    @ParameterizedTest @ValueSource(ints={500, 12000})
    void dashboardWinsBetweenVerificationAndPost(int amount) {
        long id = capture("blik", false);
        remote(intent("blik", 0), "");
        stripe.stubFor(post(urlEqualTo(REFUNDS)).inScenario("dashboard").whenScenarioStateIs("Started")
                .willSetStateTo("refunded").willReturn(badRequest().withBody("{\"error\":{\"code\":\"charge_already_refunded\"}}")));
        stripe.stubFor(get(urlPathEqualTo(PI)).inScenario("dashboard").whenScenarioStateIs("refunded")
                .willReturn(okJson(intent("blik", amount))));
        stripe.stubFor(get(urlPathEqualTo(REFUNDS)).inScenario("dashboard").whenScenarioStateIs("refunded")
                .willReturn(okJson("{\"data\":["+refund("succeeded", amount)+"],\"has_more\":false}")));
        var outcome = service.refund(id, "operator");
        assertThat(outcome.handlingStatus().name()).isEqualTo(amount == 12000?"RESOLVED":"NEEDS_REVIEW");
        if (amount < 12000) {
            assertThat(outcome.reviewReason()).isEqualTo("PARTIAL_OR_UNVERIFIED_REFUND");
        }
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)));
        assertThat(count("payment_refund")).isOne();
    }

    @Test void verifiedRetryAfterTimeoutReusesSameKeyAndBody() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        stripe.stubFor(post(urlEqualTo(REFUNDS)).inScenario("timeout").whenScenarioStateIs("Started")
                .willSetStateTo("retry").willReturn(okJson(refund("pending", 12000)).withFixedDelay(11500)));
        stripe.stubFor(post(urlEqualTo(REFUNDS)).inScenario("timeout").whenScenarioStateIs("retry")
                .willReturn(okJson(refund("pending", 12000))));
        var first = service.refund(id, "operator");
        assertThat(first.refundStatus()).isEqualTo(RefundStatus.RECONCILIATION_REQUIRED);
        jdbc.update("UPDATE payment_refund SET last_submission_at=DATE_SUB(last_submission_at, INTERVAL 3 MINUTE)");
        var second = service.refund(id, "another");
        assertThat(second.refundId()).isEqualTo(first.refundId());
        assertThat(second.refundStatus()).isEqualTo(RefundStatus.PENDING);
        var posts = stripe.findAll(postRequestedFor(urlEqualTo(REFUNDS)));
        assertThat(posts).hasSize(2);
        assertThat(posts.getFirst().getHeader("Idempotency-Key")).isEqualTo(posts.getLast().getHeader("Idempotency-Key"));
        assertThat(posts.getFirst().getBodyAsString()).isEqualTo(posts.getLast().getBodyAsString());
    }

    @Test void conflictingProviderOutcomesRestoreOriginalPaymentStatusAndNotifyOnlyOnce() {
        long id = capture("blik", false);
        remote(intent("blik", 12000), refund("succeeded", 12000));
        long refundId = service.refund(id, "operator").refundId();
        String event = "{\"type\":\"refund.updated\",\"data\":{\"object\":{\"id\":\"re_capture\"}}}";
        stripe.stubFor(get(REFUNDS+"/re_capture").willReturn(okJson(refund("failed", 12000))));
        refundWebhook.handleVerifiedRefundEvent(event);
        assertThat(incidents.get(id).refundStatus()).isEqualTo(RefundStatus.RECONCILIATION_REQUIRED);
        reconciliation.reconcileRefund(refundId);
        assertThat(incidents.get(id).paymentStatus().name()).isEqualTo("WYGASLA");
        stripe.stubFor(get(REFUNDS+"/re_capture").willReturn(okJson(refund("succeeded", 12000))));
        refundWebhook.handleVerifiedRefundEvent(event);
        reconciliation.reconcileRefund(refundId);
        assertThat(incidents.get(id).handlingStatus().name()).isEqualTo("RESOLVED");
        assertThat(events.refunds).hasSize(1);
        assertThat(events.orders).isEmpty();
    }

    @Test void cannotReplayOldUnknownSubmission() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        var snapshot = incidents.get(id);
        long refundId = transactions.prepare(snapshot, verifier.verify(snapshot), "operator");
        assertThat(refundTransactions.claimRefundForSubmission(refundId)).isPresent();
        jdbc.update("UPDATE payment_refund SET first_submission_at=DATE_SUB(first_submission_at, INTERVAL 24 HOUR)");
        assertThat(service.refund(id, "operator").getUnavailableReason()).isEqualTo("IDEMPOTENCY_WINDOW_ELAPSED");
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test void webhookRecoversAcceptedPostBeforeApplicationStoresResponse() throws Exception {
        long id = capture("blik", false);
        remote(intent("blik", 0), "");
        var snapshot = incidents.get(id);
        long refundId = transactions.prepare(snapshot, verifier.verify(snapshot), "operator");
        var claim = refundTransactions.claimRefundForSubmission(refundId).orElseThrow();
        String completed = refund("succeeded", 12000).replace("\"metadata\":{}", "\"metadata\":{\"payment_refund_id\":\""+refundId+"\"}");
        stripe.stubFor(post(REFUNDS).willReturn(okJson(completed)));
        refundClient.createFullRefund(claim.paymentIntentId(), claim.amountInMinorUnits(), claim.idempotencyKey(), refundId);
        assertThat(incidents.get(id).stripeRefundId()).isNull();
        remote(intent("blik", 12000), completed);
        stripe.stubFor(get(REFUNDS+"/re_capture").willReturn(okJson(completed)));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(()->service.refund(id, "admin-b"));
            var b = pool.submit(()->refundWebhook.handleVerifiedRefundEvent("{\"type\":\"refund.created\",\"data\":{\"object\":{\"id\":\"re_capture\"}}}"));
            a.get(20, TimeUnit.SECONDS); b.get(20, TimeUnit.SECONDS);
        }
        assertThat(incidents.get(id).refundStatus()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(events.refunds).hasSize(1);
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test void incidentMustStillMatchPaymentAndReservationUnderLock() {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        var snapshot = incidents.get(id);
        var evidence = verifier.verify(snapshot);
        jdbc.update("UPDATE payment SET paid_at=NULL WHERE id_payment=900001");
        assertThatThrownBy(() -> transactions.prepare(snapshot, evidence, "operator"))
                .isInstanceOf(LatePaymentRefundConflictException.class)
                .hasMessage("Capture or reservation changed during Stripe verification");
        jdbc.update("UPDATE payment SET paid_at=NOW() WHERE id_payment=900001");
        jdbc.update("UPDATE audit_logs SET entity_id='123' WHERE id=?", id);
        assertThatThrownBy(() -> service.refund(id, "operator"))
                .isInstanceOf(LatePaymentRefundConflictException.class)
                .hasMessage("CAPTURE_OR_RESERVATION_MISMATCH");
        assertThat(count("payment_refund")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"reservationId,1' OR '1'='1", "reservationType,ORDER/*comment*/",
            "paymentMethod,KARTA_ONLINE' --", "handlingStatus,RESOLVED OR 1=1",
            "page,-1", "size,101", "size,0", "reservationId,0"})
    @WithMockUser(authorities = "ADMIN")
    void rejectsInvalidIncidentFilters(String parameter, String value) throws Exception {
        mvc.perform(MockMvcRequestBuilders.get(BASE).param(parameter, value))
                .andExpect(status().isBadRequest());
    }

    @Test @WithMockUser(authorities = "ADMIN")
    void filteredPagesKeepFixedOrderingAndTotalEvenWithUnknownSortParameters() throws Exception {
        long first = capture("card", false);
        jdbc.update("""
                INSERT INTO audit_logs(actor_email, action, entity_type, entity_id, details)
                SELECT actor_email, action, entity_type, entity_id, details FROM audit_logs WHERE id=?
                """, first);
        long latest = jdbc.queryForObject("SELECT MAX(id) FROM audit_logs", Long.class);
        jdbc.update("""
                INSERT INTO audit_logs(actor_email, action, entity_type, entity_id, details)
                SELECT actor_email, action, entity_type, '900002', details FROM audit_logs WHERE id=?
                """, first);
        for (int page = 0; page <= 2; page++) {
            var result = mvc.perform(MockMvcRequestBuilders.get(BASE)
                            .param("reservationType", "GUEST_ORDER").param("reservationId", "900001")
                            .param("paymentMethod", "KARTA_ONLINE").param("handlingStatus", "AWAITING_DECISION")
                            .param("sort", "incident_id ASC; --").param("size", "1").param("page", String.valueOf(page)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(page))
                    .andExpect(jsonPath("$.size").value(1)).andExpect(jsonPath("$.totalElements").value(2));
            if (page == 2) {
                result.andExpect(jsonPath("$.items").isEmpty());
            } else {
                result.andExpect(jsonPath("$.items.length()").value(1))
                        .andExpect(jsonPath("$.items[0].incidentId").value(page == 0 ? latest : first))
                        .andExpect(jsonPath("$.items[0].paymentId").value(900001))
                        .andExpect(jsonPath("$.items[0].refundAvailable").value(true));
            }
        }
    }

    @Test @WithMockUser(authorities="ADMIN")
    void adminCanListAndInspectButCannotSupplyAmountOrIntent() throws Exception {
        long id = capture("card", false);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE+"?reservationType=GUEST_ORDER&reservationId=900001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].incidentId").value(id))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE)
                        .param("handlingStatus", "AWAITING_DECISION").param("paymentMethod", "KARTA_ONLINE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE)
                        .param("handlingStatus", "RESOLVED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE)
                        .param("paymentMethod", "BLIK_ONLINE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE+"/"+id))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refundAvailable").value(true));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE+"/"+id+"/refund")
                .contentType("application/json").content("{\"paymentId\":8,\"amount\":1}")).andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE+"/"+id+"/refund")
                .contentType("application/x-www-form-urlencoded").param("paymentIntentId", "pi_other"))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE+"/9999")).andExpect(status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE+"/"+id+"/refund?amount=1"))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE+"/0"))
                .andExpect(status().isBadRequest());
        assertThat(count("payment_refund")).isZero();
        stripe.verify(0, anyRequestedFor(anyUrl()));
        remote(intent("card", 0), "");
        stripe.stubFor(post(REFUNDS).willReturn(okJson(refund("pending", 12000))));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE+"/"+id+"/refund"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.handlingStatus").value("PROCESSING"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/admin/refunds"))
                .andExpect(status().isOk()).andExpect(jsonPath("$..lateCaptureIncidentId").value(org.hamcrest.Matchers.hasItem((int)id)));
    }

    @Test @WithMockUser(authorities="ADMIN")
    void verificationFailureReturnsOnlyPublicProblemDetails() throws Exception {
        long id = capture("card", false);
        stripe.stubFor(get(urlPathEqualTo(PI)).willReturn(serverError().withBody("private provider details")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/{id}/refund", id))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.detail").value("STRIPE_VERIFICATION_UNAVAILABLE"))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private provider details"))));
        assertThat(count("payment_refund")).isZero();
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test @WithMockUser(authorities="ADMIN")
    void mismatchedIntentIsAConflictWithoutSubmittingARefund() throws Exception {
        long id = capture("card", false);
        remote(intent("card", 0).replace("pi_capture", "pi_another"), "");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/{id}/refund", id))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("PAYMENT_INTENT_MISMATCH"));
        assertThat(count("payment_refund")).isZero();
        stripe.verify(0, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test @WithMockUser(authorities="ADMIN")
    void expiredPaymentIdWithoutAuditIncidentCannotStartARefund() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/900001/refund"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").value("Late payment incident not found"));
        stripe.verify(0, anyRequestedFor(anyUrl()));
        assertThat(count("payment_refund")).isZero();
    }

    @Test
    void checkoutReconciliationCanApplyAnInFlightSessionDuringTheRefund() throws Exception {
        long id = capture("card", false);
        remote(intent("card", 0), "");
        stripe.stubFor(post(REFUNDS).willReturn(okJson(refund("succeeded", 12000))));
        var session = json.readTree("""
                {"id":"cs_late","metadata":{"paymentId":"900001"},"mode":"payment","status":"complete",
                 "payment_status":"paid","payment_intent":"pi_capture","currency":"pln","amount_total":12000,
                 "payment_method_types":["card"]}
                """);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var checkout = pool.submit(() -> {
                start.await();
                return checkoutAttempts.applySession(900001L, "cs_late", session);
            });
            var decision = pool.submit(() -> {
                start.await();
                return service.refund(id, "operator");
            });
            assertThat(checkout.get(20, TimeUnit.SECONDS)).isEqualTo(StripeWebhookService.CheckoutOutcome.TERMINAL);
            assertThat(decision.get(20, TimeUnit.SECONDS).handlingStatus()).isEqualTo(LatePaymentIncident.HandlingStatus.RESOLVED);
        }
        assertThat(incidents.get(id).reservationStatus().name()).isEqualTo("ANULOWANE");
        assertThat(count("appointment_slot")).isZero();
        assertThat(events.orders).isEmpty();
        assertThat(events.refunds).hasSize(1);
        stripe.verify(1, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test
    void openApiDescribesTheIncidentDecisionAndResponse() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['" + BASE + "/{incidentId}/refund'].post.responses['200']").exists())
                .andExpect(jsonPath("$.paths['" + BASE + "/{incidentId}/refund'].post.requestBody").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.LatePaymentIncident.properties.handlingStatus").exists())
                .andExpect(jsonPath("$.components.schemas.LatePaymentIncident.properties.refundAvailable").exists())
                .andExpect(jsonPath("$.components.schemas.LatePaymentIncident.properties.eligible").doesNotExist());
    }

    @Test @WithMockUser(authorities="USER") void ordinaryCustomerCannotRefund() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE+"/1/refund")).andExpect(status().isForbidden());
    }

    @Test void anonymousCannotReadIncidents() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(BASE)).andExpect(status().is4xxClientError());
    }

    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table, Integer.class); }

    @TestConfiguration static class EventConfig {
        @Bean Events lateRefundEvents() { return new Events(); }
    }
    static class Events {
        final ConcurrentLinkedQueue<RefundSucceededEvent> refunds = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<OrderCreatedEvent> orders = new ConcurrentLinkedQueue<>();
        @TransactionalEventListener void refunded(RefundSucceededEvent e) { refunds.add(e); }
        @TransactionalEventListener void confirmed(OrderCreatedEvent e) { orders.add(e); }
    }
}
