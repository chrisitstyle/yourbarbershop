package pl.barbershopproject.barbershop.integration.payment;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutAbsenceConfirmationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutSessionVerificationRequestDTO;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;
import pl.barbershopproject.barbershop.payment.*;
import pl.barbershopproject.barbershop.payment.checkout.*;
import pl.barbershopproject.barbershop.payment.checkout.exception.CheckoutIncidentConflictException;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkService;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutService;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Sql("/sql/payment/checkout-session-propagation-setup.sql")
class CheckoutReconciliationIntegrationTest extends BaseIntegrationTest {
    private static final String INCIDENTS = "/admin/checkout-incidents";
    private static final long ID = 900001;
    private static final String COLLECTION = "/v1/checkout/sessions";
    private static final String SESSION = "cs_reconcile";
    private static final String RESOURCE = COLLECTION + "/" + SESSION;
    private static final String CREATED = "{\"id\":\"cs_reconcile\",\"url\":\"https://checkout.stripe.test/session\"}";
    private static final WireMockServer api = new WireMockServer(options().dynamicPort());
    static { api.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", api::baseUrl);
        registry.add("application.checkout.enabled", () -> "true");
        registry.add("application.checkout.interval", () -> "1d");
        registry.add("application.checkout.max-attempts", () -> "2");
    }

    @AfterAll static void stop() { api.stop(); }

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PaymentRepository payments;
    @Autowired private CheckoutReconciliationScheduler scheduler;
    @Autowired private CheckoutReconciliationProperties settings;
    @Autowired private CheckoutReconciliationService reconciliation;
    @Autowired private CheckoutAttemptStore attempts;
    @MockitoSpyBean private StripeCheckoutService stripe;
    @Autowired private StripeWebhookService webhook;
    @Autowired private PaymentLinkService links;

    @BeforeEach
    void prepare() {
        api.resetAll();
        jdbc.update("""
                UPDATE payment SET checkout_hold_until='2026-01-17', checkout_next_check_at='2026-01-17',
                       stripe_checkout_idempotency_key='persistent-key' WHERE id_payment=?
                """, ID);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_guest_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+5 FROM offsets WHERE n < 25)
                SELECT TIMESTAMPADD(MINUTE,n,visit_date),id_guest_order FROM guest_order CROSS JOIN offsets
                WHERE id_guest_order=900001
                """);
    }

    @ParameterizedTest
    @CsvSource({"KARTA_ONLINE,card,true", "BLIK_ONLINE,blik,false"})
    void lostPostIsReplayedVerbatimAndOnlyVerifiedExpiryReleasesSlot(PaymentMethod method, String type, boolean registered)
            throws Exception {
        jdbc.update("UPDATE payment SET payment_method=? WHERE id_payment=?", method.name(), ID);
        if (registered) {
            jdbc.update("""
                    INSERT INTO user_order(id_order,id_user,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    SELECT id_guest_order,(SELECT MIN(id_user) FROM user),order_date,visit_date,booked_offer_name,
                           booked_offer_price,order_status FROM guest_order WHERE id_guest_order=?
                    """, ID);
            jdbc.update("UPDATE appointment_slot SET id_order=?, id_guest_order=NULL WHERE id_guest_order=?", ID, ID);
            jdbc.update("UPDATE payment SET id_order=?, id_guest_order=NULL WHERE id_payment=?", ID, ID);
        }
        api.stubFor(post(COLLECTION).inScenario("lost").whenScenarioStateIs("Started").willSetStateTo("created")
                .willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        api.stubFor(post(COLLECTION).inScenario("lost").whenScenarioStateIs("created").willReturn(okJson(CREATED)));
        assertThatThrownBy(() -> stripe.createCheckoutSession(request(method))).isInstanceOf(ResourceAccessException.class);
        assertThat(payment().getStripeCheckoutSessionId()).isNull();
        assertThat(payment().getCheckoutOriginalForm()).contains("persistent-key", "Original offer");

        due();
        stubOpenThenExpired(type);
        var secondScheduler = new CheckoutReconciliationScheduler(payments, settings, reconciliation, clock);
        race(scheduler::reconcileDuePayments, secondScheduler::reconcileDuePayments);
        scheduler.reconcileDuePayments();

        var posts = api.findAll(postRequestedFor(urlEqualTo(COLLECTION)));
        assertThat(posts).hasSize(2);
        assertThat(posts.getFirst().getBodyAsString()).isEqualTo(posts.getLast().getBodyAsString());
        assertThat(posts).allSatisfy(post -> assertThat(post.getHeader("Idempotency-Key"))
                .isEqualTo("checkout-session-payment-persistent-key"));
        api.verify(1, postRequestedFor(urlEqualTo(RESOURCE + "/expire")));
        assertThat(payment().getStripeCheckoutSessionId()).isEqualTo(SESSION);
        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(jdbc.queryForObject(registered ? "SELECT order_status FROM user_order WHERE id_order=900001"
                : "SELECT order_status FROM guest_order WHERE id_guest_order=900001", String.class)).isEqualTo("ANULOWANE");
        assertThat(slots()).isZero();
        assertThatThrownBy(() -> links.resolveForPayment(ID)).isInstanceOf(PaymentLinkUnavailableException.class);
    }

    @Test
    void expiryAtTheDeadlineRacingWithAMoveReleasesTheHoldInBothPublicCalendars() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
        long adminId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email='admin@test.com'", Long.class);
        var admin = new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN);
        var auth = UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities());
        Payment pending = payment();
        pending.setCheckoutHoldUntil(clock.instant());
        pending.setCheckoutNextCheckAt(clock.instant());
        payments.saveAndFlush(pending);
        assertThat(payment().getCheckoutHoldUntil()).isEqualTo(clock.instant());
        assertThat(slots()).isEqualTo(6);
        // A 30-minute hold at noon excludes 11:45, 12:00 and 12:15 on the public grid.
        assertPublicAvailability(mvc, false, 40);

        race(scheduler::reconcileDuePayments, () -> assertDoesNotThrow(() ->
                mvc.perform(MockMvcRequestBuilders.post("/admin/appointments/guest-order/{id}/reschedule", ID)
                                .with(authentication(auth)).header("Idempotency-Key", "move-during-expiry")
                                .contentType("application/json").content("""
                                        {"newStart":"2026-08-04T14:00:00","expectedVersion":0,"sendNotification":false}
                                        """))
                        .andExpect(status().isConflict())));

        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM guest_order WHERE id_guest_order=? AND version=1
                AND order_status='ANULOWANE' AND visit_date='2026-08-04 12:00:00'
                """, Integer.class, ID)).isOne();
        assertThat(slots()).isZero();
        assertPublicAvailability(mvc, true, 43);
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    private void assertPublicAvailability(MockMvc mvc, boolean noonAvailable, int startCount) throws Exception {
        String offerId = jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind='dreadlocks'", String.class);
        mvc.perform(MockMvcRequestBuilders.get("/appointments/availability")
                        .param("offerId", offerId).param("date", "2026-08-04"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[12].time").value("12:00"))
                .andExpect(jsonPath("$.slots[12].available").value(noonAvailable));
        mvc.perform(MockMvcRequestBuilders.get("/appointments/availability/monthly")
                        .param("offerId", offerId).param("month", "2026-08"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[3].availableStartCount").value(startCount));
    }

    @Test
    void crashBeforeFirstPostReleasesOnlyAnUnstartedHold() {
        due();
        scheduler.reconcileDuePayments();
        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(slots()).isZero();
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void applicationCrashAfterCreateAndConcurrentCustomerRetryReuseOriginalParameters() throws Exception {
        api.stubFor(post(COLLECTION).willReturn(okJson(CREATED)));
        // Stripe returned; process died before the normal assignSession transaction.
        stripe.createCheckoutSession(request(PaymentMethod.KARTA_ONLINE));
        assertThat(payment().getStripeCheckoutSessionId()).isNull();
        jdbc.update("UPDATE payment SET checkout_next_check_at='2026-01-15' WHERE id_payment=?", ID);
        api.stubFor(get(RESOURCE).willReturn(okJson(object("card", "open", "unpaid")
                .replace("\"mode\"", "\"expires_at\":1900000000,\"url\":\"https://checkout.stripe.test/session\",\"mode\""))));
        race(scheduler::reconcileDuePayments, () ->
                assertThat(links.resolveForPayment(ID)).isEqualTo("https://checkout.stripe.test/session"));
        var requests = api.findAll(postRequestedFor(urlEqualTo(COLLECTION)));
        assertThat(requests).hasSizeBetween(2, 3);
        assertThat(requests).allSatisfy(post -> {
            assertThat(post.getHeader("Idempotency-Key")).isEqualTo("checkout-session-payment-persistent-key");
            assertThat(post.getBodyAsString()).isEqualTo(requests.getFirst().getBodyAsString());
        });
        assertThat(payment().getStripeCheckoutSessionId()).isEqualTo(SESSION);
        assertThat(slots()).isEqualTo(6);
    }

    @Test
    void timeoutBeforeStripeExecutesRecoversFirstSessionAfterDeadline() {
        // The gateway times out before a Checkout Session has been created.
        api.stubFor(post(COLLECTION).inScenario("timeout").whenScenarioStateIs("Started")
                .willSetStateTo("not-executed").willReturn(aResponse().withFixedDelay(11500).withStatus(503)));
        api.stubFor(post(COLLECTION).inScenario("timeout").whenScenarioStateIs("not-executed").willReturn(okJson(CREATED)));
        assertThatThrownBy(() -> stripe.createCheckoutSession(request(PaymentMethod.KARTA_ONLINE)))
                .isInstanceOf(ResourceAccessException.class).hasRootCauseInstanceOf(HttpTimeoutException.class);
        due();
        stubOpenThenExpired("card");
        assertThatThrownBy(() -> links.resolveForPayment(ID)).isInstanceOf(PaymentLinkUnavailableException.class);
        scheduler.reconcileDuePayments();
        api.verify(2, postRequestedFor(urlEqualTo(COLLECTION)).withHeader("Idempotency-Key",
                equalTo("checkout-session-payment-persistent-key")));
        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(slots()).isZero();
    }

    @Test
    void timeoutAfterStripeExecutesRecoversCachedResponse() {
        api.stubFor(post(COLLECTION).inScenario("timeout").whenScenarioStateIs("Started")
                .willSetStateTo("created").willReturn(okJson(CREATED).withFixedDelay(11500)));
        api.stubFor(post(COLLECTION).inScenario("timeout").whenScenarioStateIs("created").willReturn(okJson(CREATED)));
        assertThatThrownBy(() -> stripe.createCheckoutSession(request(PaymentMethod.KARTA_ONLINE)))
                .isInstanceOf(ResourceAccessException.class).hasRootCauseInstanceOf(HttpTimeoutException.class);
        assertThat(payment().getStripeCheckoutSessionId()).isNull();
        jdbc.update("UPDATE payment SET checkout_next_check_at='2026-01-15' WHERE id_payment=?", ID);
        scheduler.reconcileDuePayments();
        assertThat(payment().getStripeCheckoutSessionId()).isEqualTo(SESSION);
        assertThat(slots()).isEqualTo(6);
        api.verify(2, postRequestedFor(urlEqualTo(COLLECTION)).withHeader("Idempotency-Key",
                equalTo("checkout-session-payment-persistent-key")));
        api.verify(0, postRequestedFor(urlEqualTo(RESOURCE + "/expire")));
    }

    @Test
    void unavailableStripePreservesSlotAndEscalatesAtRetryLimit() {
        api.stubFor(post(COLLECTION).willReturn(serviceUnavailable()));
        assertThatThrownBy(() -> stripe.createCheckoutSession(request(PaymentMethod.KARTA_ONLINE)))
                .isInstanceOf(RestClientResponseException.class);
        due();
        scheduler.reconcileDuePayments();
        assertThat(payment().getCheckoutReviewDueAt()).isNull();
        assertThat(slots()).isEqualTo(6);
        due();
        scheduler.reconcileDuePayments();
        scheduler.reconcileDuePayments();
        assertThat(payment().getCheckoutReviewReason()).isEqualTo("STRIPE_VERIFICATION_FAILED");
        assertThat(payment().getCheckoutReviewDueAt()).isEqualTo(clock.instant().plusSeconds(3600));
        api.verify(3, postRequestedFor(urlEqualTo(COLLECTION)));
        assertThat(slots()).isEqualTo(6);
    }

    @Test
    void oldKeyNeedsExternalEvidenceAndDelayedManualIntervention() {
        attempts.begin(ID, "original-header", Map.of("mode", "payment"));
        jdbc.update("""
                UPDATE payment SET checkout_attempt_started_at='2026-01-14 20:00:00',
                       checkout_original_form=JSON_SET(checkout_original_form,'$.startedAt','2026-01-14T20:00:00Z')
                WHERE id_payment=?
                """, ID);
        due();
        scheduler.reconcileDuePayments();
        assertThat(payment().getCheckoutReviewReason()).isEqualTo("ORIGINAL_POST_UNAVAILABLE");
        api.verify(0, anyRequestedFor(anyUrl()));
        assertThatThrownBy(() -> attempts.confirmNoSession(ID, "admin", "case_123"))
                .isInstanceOf(CheckoutIncidentConflictException.class)
                .hasMessage("Brak podstaw do ręcznego zamknięcia płatności");
        assertThat(slots()).isEqualTo(6);
        jdbc.update("UPDATE payment SET checkout_attempt_started_at='2026-01-13' WHERE id_payment=?", ID);
        attempts.confirmNoSession(ID, "admin", "case_123");
        assertThat(slots()).isZero();
        assertThat(payment().getCheckoutReviewResolution()).contains("admin", "case_123");
        assertThatThrownBy(() -> attempts.confirmNoSession(ID, "admin", "case_123"))
                .isInstanceOf(CheckoutIncidentConflictException.class)
                .hasMessage("Brak podstaw do ręcznego zamknięcia płatności");
    }

    @Test
    void unknownSessionRequiresReviewAndVerifiedAdminResolution() {
        known();
        api.stubFor(get(RESOURCE).willReturn(okJson(object("card", "complete", "unpaid"))));
        scheduler.reconcileDuePayments();
        assertThat(payment().getCheckoutReviewDueAt()).isNotNull();
        assertThat(slots()).isEqualTo(6);
        assertThatThrownBy(() -> reconciliation.resolveIncident(ID, "cs_unrelated")).isInstanceOf(IllegalArgumentException.class);
        api.stubFor(get(RESOURCE).willReturn(okJson(object("blik", "open", "unpaid"))));
        assertThatThrownBy(() -> reconciliation.resolveIncident(ID, SESSION)).isInstanceOf(IllegalArgumentException.class);
        api.verify(0, postRequestedFor(urlEqualTo(RESOURCE + "/expire")));
        stubOpenThenExpired("card");
        assertThat(reconciliation.resolveIncident(ID, SESSION)).isEqualTo(StripeWebhookService.CheckoutOutcome.TERMINAL);
        assertThat(slots()).isZero();
    }

    @Test
    void expiryRaceWithSuccessfulWebhookKeepsPaidSlot() throws Exception {
        known();
        api.stubFor(get(RESOURCE).willReturn(okJson(object("card", "open", "unpaid"))));
        api.stubFor(post(RESOURCE + "/expire").willReturn(badRequest()));
        var expireStarted = new CountDownLatch(1);
        var webhookCommitted = new CountDownLatch(1);
        Mockito.doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            expireStarted.countDown();
            assertThat(webhookCommitted.await(5, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(stripe).expire(SESSION);

        race(scheduler::reconcileDuePayments, () -> {
            try {
                assertThat(expireStarted.await(5, TimeUnit.SECONDS)).isTrue();
                webhook.handleEvent("{\"type\":\"checkout.session.completed\",\"data\":{\"object\":"
                        + object("card", "complete", "paid") + "}}");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            } finally {
                webhookCommitted.countDown();
            }
        });
        api.verify(1, postRequestedFor(urlEqualTo(RESOURCE + "/expire")));
        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(slots()).isEqualTo(6);
    }

    @Test
    void captureAfterReconciliationExpiryIsAuditedOnce() {
        known();
        api.stubFor(get(RESOURCE).willReturn(okJson(object("card", "expired", "unpaid"))));
        scheduler.reconcileDuePayments();
        String captured = "{\"type\":\"checkout.session.completed\",\"data\":{\"object\":" + object("card","complete","paid") + "}}";
        webhook.handleEvent(captured);
        webhook.handleEvent(captured);
        assertThat(payment().getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(slots()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action='PAYMENT_CAPTURE_REQUIRES_REVIEW'", Integer.class)).isOne();
    }

    @Test
    @WithMockUser(authorities = "USER")
    void customerCannotListOrResolveIncidents() throws Exception {
        MockMvc mvc = incidentMvc();

        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS))
                .andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID)).andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/verify-session", ID)
                        .contentType("application/json").content("{\"sessionId\":\"cs_test\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/900001/confirm-absence")
                        .contentType("application/json").content("{\"stripeSupportCase\":\"case_123\"}"))
                .andExpect(status().isForbidden());
        assertThat(slots()).isEqualTo(6);
    }

    @ParameterizedTest
    @MethodSource("invalidIncidentRequests")
    @WithMockUser(authorities = "ADMIN")
    void invalidIncidentRequestIdentifiesTheRejectedField(String operation, String field, String value)
            throws Exception {
        String body = value == null ? "{}" : "{\"%s\":\"%s\"}".formatted(field, value);

        incidentMvc().perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/{operation}", ID, operation)
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$." + field).isNotEmpty());

        api.verify(0, anyRequestedFor(anyUrl()));
        assertThat(slots()).isEqualTo(6);
    }

    private static Stream<Arguments> invalidIncidentRequests() {
        return Stream.of(
                Arguments.of("verify-session", "sessionId", null),
                Arguments.of("verify-session", "sessionId", " "),
                Arguments.of("verify-session", "sessionId", "cs_"),
                Arguments.of("verify-session", "sessionId", "pi_test"),
                Arguments.of("verify-session", "sessionId", "cs_bad-id"),
                Arguments.of("verify-session", "sessionId", "cs_" + "a".repeat(251)),
                Arguments.of("confirm-absence", "stripeSupportCase", null),
                Arguments.of("confirm-absence", "stripeSupportCase", " "),
                Arguments.of("confirm-absence", "stripeSupportCase", "a".repeat(161))
        );
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void validSessionIdBoundariesReachTheIncidentEligibilityCheck() throws Exception {
        MockMvc mvc = incidentMvc();

        // This payment has not been escalated. Valid input reaches the business conflict.
        for (String sessionId : List.of("cs_A", "cs_9_" + "a".repeat(248))) {
            mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/verify-session", ID)
                            .contentType("application/json").content("{\"sessionId\":\"" + sessionId + "\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(status().reason("Brak incydentu po terminie płatności"));
        }
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void verifiesTheRequestedSessionAndReturnsItsOutcome(@Autowired ObjectMapper json) throws Exception {
        escalatePayment(clock.instant().minus(Duration.ofHours(2)));
        api.stubFor(get(RESOURCE).willReturn(okJson(object("card", "expired", "unpaid"))));
        String body = "{\"sessionId\":\"cs_reconcile\"}";
        var request = json.readValue(body, AdminCheckoutSessionVerificationRequestDTO.class);
        assertThat(request.sessionId()).isEqualTo(SESSION);
        assertThat(json.writeValueAsString(request)).isEqualTo(body);

        incidentMvc().perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/verify-session", ID)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(content().string("\"TERMINAL\""));

        api.verify(1, getRequestedFor(urlEqualTo(RESOURCE)));
        assertThat(slots()).isZero();
    }

    @Test
    @WithMockUser(username = "support-admin", authorities = "ADMIN")
    void recordsTheFullSupportCaseWithTheAuthenticatedAdministrator(@Autowired ObjectMapper json) throws Exception {
        escalatePayment(clock.instant().minus(Duration.ofHours(48)));
        String supportCase = "CASE-" + "7".repeat(155);
        String body = "{\"stripeSupportCase\":\"" + supportCase + "\"}";
        var request = json.readValue(body, AdminCheckoutAbsenceConfirmationRequestDTO.class);
        assertThat(request.stripeSupportCase()).isEqualTo(supportCase);
        assertThat(json.writeValueAsString(request)).isEqualTo(body);

        incidentMvc().perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/confirm-absence", ID)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        assertThat(payment().getCheckoutReviewResolution()).startsWith("support-admin | ").endsWith(supportCase);
        assertThat(slots()).isZero();
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void prematureManualResolutionPreservesServletConflictAndReservation() throws Exception {
        MockMvc mvc = incidentMvc();

        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/confirm-absence", ID)
                        .contentType("application/json").content("{\"stripeSupportCase\":\"case_123\"}"))
                .andExpect(status().isConflict())
                .andExpect(status().reason("Brak podstaw do ręcznego zamknięcia płatności"))
                .andExpect(content().string(""));
        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/verify-session", ID)
                        .contentType("application/json").content("{\"sessionId\":\"cs_test\"}"))
                .andExpect(status().isConflict())
                .andExpect(status().reason("Brak incydentu po terminie płatności"))
                .andExpect(content().string(""));
        api.verify(0, anyRequestedFor(anyUrl()));
        assertThat(slots()).isEqualTo(6);
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void adminCanInspectLegacyIncidentWithoutStartingANewPost() throws Exception {
        jdbc.update("UPDATE payment SET checkout_attempt_started_at='2025-01-01' WHERE id_payment=?", ID);
        due();
        scheduler.reconcileDuePayments();
        MockMvc mvc = incidentMvc();

        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].idPayment").value(ID))
                .andExpect(jsonPath("$[0].checkoutReviewDueAt").exists())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].reservationType").value("GUEST_ORDER"))
                .andExpect(jsonPath("$[0].detectedAt").exists())
                .andExpect(jsonPath("$[0].captured").value(false))
                .andExpect(jsonPath("$[0].absenceAvailable").value(true))
                .andExpect(jsonPath("$[0].checkoutOriginalForm").doesNotExist());
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS).param("reservationId", "1"))
                .andExpect(jsonPath("$").isEmpty());
        assertThat(slots()).isEqualTo(6);
        attempts.confirmNoSession(ID, "admin", "CASE-123456");

        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "0"))
                .andExpect(content().json("[]"));
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID))
                .andExpect(jsonPath("$.paymentStatus").value("WYGASLA"))
                .andExpect(jsonPath("$.reservationStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.absenceAvailable").value(false));
        api.verify(0, anyRequestedFor(anyUrl()));
        assertThat(slots()).isZero();
    }

    @Test
    void anonymousRequestsCannotReadOrResolveIncidents() throws Exception {
        MockMvc mvc = incidentMvc();

        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS)).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID)).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/verify-session", ID)
                        .contentType("application/json").content("{\"sessionId\":\"cs_test\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.post(INCIDENTS + "/{id}/confirm-absence", ID)
                        .contentType("application/json").content("{\"stripeSupportCase\":\"case_123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void invalidPaymentIdKeepsThePublicPathVariableName() throws Exception {
        incidentMvc().perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$[0].fieldName").value("id"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void unreviewedAndUnknownPaymentsHaveNoIncidentDetails() throws Exception {
        MockMvc mvc = incidentMvc();

        var emptyPage = SqlStatementRecorder.measure(() -> mvc.perform(MockMvcRequestBuilders.get(INCIDENTS))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "0"))
                .andExpect(content().json("[]")).andReturn());

        assertThat(emptyPage.statements()).hasSize(1);
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID)).andExpect(status().isNotFound());
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID + 1)).andExpect(status().isNotFound());
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @ParameterizedTest
    @CsvSource({"1, false", "0, true", "-1, true"})
    @WithMockUser(authorities = "ADMIN")
    void absenceBecomesAvailableExactlyAt48HoursOnBothReads(long attemptOffsetMicros, boolean available)
            throws Exception {
        // DATETIME(6) distinguishes the two instants immediately adjacent to the inclusive cutoff.
        Instant cutoff = clock.instant().minus(Duration.ofHours(48));
        escalatePayment(cutoff.plus(attemptOffsetMicros, ChronoUnit.MICROS));
        MockMvc mvc = incidentMvc();

        String expectedIncident = """
                {
                  "idPayment": 900001, "reservationId": 900001, "reservationType": "GUEST_ORDER",
                  "reservationStatus": "NOWE", "paymentMethod": "KARTA_ONLINE",
                  "paymentStatus": "OCZEKUJE_NA_PLATNOSC", "amount": 120.00, "currency": "PLN",
                  "detectedAt": "2026-01-16T12:00:00Z", "attemptCount": 0, "paymentIntentId": null,
                  "absenceAvailable": %b, "captured": false, "stripeCheckoutSessionId": null,
                  "checkoutHoldUntil": "2026-01-16T11:59:00Z", "checkoutReviewDueAt": "2026-01-16T13:00:00Z",
                  "checkoutReviewReason": "RETRY_LIMIT"
                }
                """.formatted(available);

        var page = SqlStatementRecorder.measure(() -> mvc.perform(MockMvcRequestBuilders.get(INCIDENTS)
                        .param("paymentMethod", "KARTA_ONLINE").param("reservationId", Long.toString(ID)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(header().string("Access-Control-Expose-Headers", "X-Total-Count"))
                .andExpect(content().json("[" + expectedIncident + "]", JsonCompareMode.STRICT))
                .andReturn());

        var details = SqlStatementRecorder.measure(() -> mvc.perform(MockMvcRequestBuilders.get(INCIDENTS + "/{id}", ID))
                .andExpect(status().isOk())
                .andExpect(content().json(expectedIncident, JsonCompareMode.STRICT))
                .andReturn());

        assertThat(page.statements()).hasSize(1);
        assertThat(details.statements()).hasSize(1);
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void fullPageCountsAllMatchesAndOrdersByDeadlineThenPaymentId() throws Exception {
        escalatePayment(null);
        jdbc.update("""
                INSERT INTO user_order(id_order, id_user, order_date, visit_date, booked_offer_name,
                                       booked_offer_price, order_status)
                SELECT id_guest_order, (SELECT MIN(id_user) FROM user), order_date, visit_date,
                       booked_offer_name, booked_offer_price, order_status
                FROM guest_order WHERE id_guest_order = ?
                """, ID);
        jdbc.update("""
                INSERT INTO payment(id_payment, id_order, payment_method, payment_status, amount, currency,
                                    created_at, checkout_review_due_at)
                SELECT ?, id_guest_order, 'BLIK_ONLINE', payment_status, amount, currency,
                       created_at, checkout_review_due_at
                FROM payment WHERE id_payment = ?
                """, ID + 1, ID);
        MockMvc mvc = incidentMvc();

        var page = SqlStatementRecorder.measure(() -> mvc.perform(MockMvcRequestBuilders.get(INCIDENTS)
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "2"))
                .andExpect(jsonPath("$[0].idPayment").value(ID))
                .andExpect(jsonPath("$[0].absenceAvailable").value(false))
                .andExpect(jsonPath("$[1].reservationType").value("ORDER"))
                .andExpect(jsonPath("$[1].idPayment").value(ID + 1))
                .andReturn());

        assertThat(page.statements()).hasSize(2);
        jdbc.update("UPDATE payment SET checkout_review_due_at = '2026-01-15' WHERE id_payment = ?", ID + 1);
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS).param("size", "1"))
                .andExpect(header().string("X-Total-Count", "2"))
                .andExpect(jsonPath("$[0].idPayment").value(ID + 1));
        mvc.perform(MockMvcRequestBuilders.get(INCIDENTS).param("paymentMethod", "BLIK_ONLINE"))
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].idPayment").value(ID + 1));
        api.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void incidentOperationsKeepTheirIdentifiersAndSchemas(@Autowired ObjectMapper json) throws Exception {
        JsonNode docs = json.readTree(incidentMvc().perform(MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        JsonNode paths = docs.path("paths");
        JsonNode details = paths.path(INCIDENTS + "/{id}").path("get");
        JsonNode verification = paths.path(INCIDENTS + "/{id}/verify-session").path("post");
        JsonNode confirmation = paths.path(INCIDENTS + "/{id}/confirm-absence").path("post");

        assertThat(paths.path(INCIDENTS).at("/get/operationId").asString()).isEqualTo("incidents");
        assertThat(details.path("operationId").asString()).isEqualTo("detail");
        assertThat(verification.path("operationId").asString()).isEqualTo("verify");
        assertThat(confirmation.path("operationId").asString()).isEqualTo("confirmAbsence");
        for (JsonNode operation : List.of(details, verification, confirmation)) {
            assertThat(operation.at("/parameters/0/name").asString()).isEqualTo("id");
            assertThat(operation.at("/parameters/0/in").asString()).isEqualTo("path");
        }

        String requestSchema = "/requestBody/content/application~1json/schema/$ref";
        assertThat(verification.at(requestSchema).asString()).isEqualTo("#/components/schemas/Session");
        assertThat(confirmation.at(requestSchema).asString()).isEqualTo("#/components/schemas/AbsenceEvidence");

        String responseSchema = "/get/responses/200/content/application~1json/schema";

        assertThat(paths.path(INCIDENTS).at(responseSchema + "/items/$ref").asString())
                .isEqualTo("#/components/schemas/CheckoutIncident");
        assertThat(paths.path(INCIDENTS + "/{id}").at(responseSchema + "/$ref").asString())
                .isEqualTo("#/components/schemas/CheckoutIncident");
        assertThat(docs.at("/components/schemas/CheckoutIncident/properties").propertyNames())
                .containsExactlyInAnyOrder("idPayment", "reservationId", "reservationType", "reservationStatus",
                        "paymentMethod", "paymentStatus", "amount", "currency", "detectedAt", "attemptCount",
                        "paymentIntentId", "absenceAvailable", "captured", "stripeCheckoutSessionId",
                        "checkoutHoldUntil", "checkoutReviewDueAt", "checkoutReviewReason");
    }

    private MockMvc incidentMvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private void escalatePayment(Instant attemptStartedAt) {
        Payment payment = payment();
        payment.setCheckoutAttemptStartedAt(attemptStartedAt);
        payment.setCheckoutNextCheckAt(null);
        payment.setCheckoutHoldUntil(clock.instant().minusSeconds(60));
        payment.setCheckoutReviewStartedAt(clock.instant());
        payment.setCheckoutReviewDueAt(clock.instant().plusSeconds(3600));
        payment.setCheckoutReviewReason("RETRY_LIMIT");
        payments.saveAndFlush(payment);
    }

    private void known() {
        jdbc.update("UPDATE payment SET stripe_checkout_session_id=? WHERE id_payment=?", SESSION, ID);
        due();
    }

    private void due() {
        jdbc.update("UPDATE payment SET checkout_hold_until='2026-01-15',checkout_next_check_at='2026-01-15' WHERE id_payment=?", ID);
    }

    private void stubOpenThenExpired(String type) {
        api.stubFor(get(RESOURCE).inScenario("expire").whenScenarioStateIs("Started")
                .willReturn(okJson(object(type, "open", "unpaid"))));
        api.stubFor(post(RESOURCE + "/expire").inScenario("expire").whenScenarioStateIs("Started")
                .willSetStateTo("expired").willReturn(okJson("{}")));
        api.stubFor(get(RESOURCE).inScenario("expire").whenScenarioStateIs("expired")
                .willReturn(okJson(object(type, "expired", "unpaid"))));
    }

    private static String object(String type, String status, String paymentStatus) {
        return """
                {"id":"cs_reconcile","mode":"payment","metadata":{"paymentId":"900001"},"payment_method_types":["%s"],
                 "status":"%s","payment_status":"%s","currency":"pln","amount_total":12000,"payment_intent":"pi_reconcile"}
                """.formatted(type, status, paymentStatus);
    }

    private static void race(Runnable first, Runnable second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { barrier.await(5, TimeUnit.SECONDS); first.run(); return null; });
            var b = workers.submit(() -> { barrier.await(5, TimeUnit.SECONDS); second.run(); return null; });
            a.get(20, TimeUnit.SECONDS);
            b.get(20, TimeUnit.SECONDS);
        }
    }

    private Payment payment() { return payments.findById(ID).orElseThrow(); }
    private int slots() { return jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class); }

    private PaymentCheckoutRequest request(PaymentMethod method) {
        return new PaymentCheckoutRequest(ID, method, PaymentStatus.OCZEKUJE_NA_PLATNOSC, "persistent-key",
                new BigDecimal("120.00"), "PLN", "Original offer");
    }
}
