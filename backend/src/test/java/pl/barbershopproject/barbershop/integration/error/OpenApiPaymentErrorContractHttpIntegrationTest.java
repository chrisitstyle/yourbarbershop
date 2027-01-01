package pl.barbershopproject.barbershop.integration.error;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkTokenService;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/** Compares payment errors, including a Stripe outage, with the generated OpenAPI document. */
class OpenApiPaymentErrorContractHttpIntegrationTest extends BaseIntegrationTest {

    private static final WireMockServer STRIPE = new WireMockServer(options().dynamicPort());
    private static final String MISSING_ID = "999999";

    static {
        STRIPE.start();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentLinkTokenService paymentLinkTokenService;

    @Value("${stripe.webhook-secret}")
    private String webhookSecret;

    private HttpApiClient client;
    private ErrorResponseContract contract;

    @DynamicPropertySource
    static void stripeProperties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", STRIPE::baseUrl);
    }

    @BeforeEach
    void bookDuringStripeOutage() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        STRIPE.resetAll();
        STRIPE.stubFor(any(anyUrl()).willReturn(serverError()));
        contract.assertError(500, "POST /orders", "/orders", USER, """
                {"idOffer":%d,"visitDate":"2026-02-05T10:00:00","paymentMethod":"KARTA_ONLINE"}
                """.formatted(queryForNumber("SELECT MAX(id_offer) FROM offer")), Map.of("Idempotency-Key", "outage"));
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @AfterAll
    static void stopStripe() {
        STRIPE.stop();
    }

    @Test
    void guestBookingFailsWhenCheckoutCannotBeCreated() throws Exception {
        contract.assertError(500, "POST /guestorders", "/guestorders", ANONYMOUS, """
                {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"guest@example.com",
                 "idOffer":%d,"visitDate":"2026-02-05T12:00:00","paymentMethod":"KARTA_ONLINE"}
                """.formatted(queryForNumber("SELECT MAX(id_offer) FROM offer")), Map.of("Idempotency-Key", "guest"));
    }

    @Test
    void paymentLinkErrors() throws Exception {
        String operation = "POST /payments/link/{token}/checkout";
        String checkout = "/payments/link/" + token(paymentId()) + "/checkout";
        error(500, operation, checkout, ANONYMOUS, null);
        error(400, operation, "/payments/link/invalid/checkout", ANONYMOUS, null);
        error(404, operation, "/payments/link/" + token(Long.parseLong(MISSING_ID)) + "/checkout", ANONYMOUS, null);
        error(404, "GET /payments/link/{token}/status",
                "/payments/link/" + token(Long.parseLong(MISSING_ID)) + "/status", ANONYMOUS, null);

        jdbc.update("UPDATE payment SET payment_status = 'OPLACONA'");
        error(409, operation, checkout, ANONYMOUS, null);
    }

    @Test
    void checkoutIncidentErrors() throws Exception {
        String verify = "POST /admin/checkout-incidents/{id}/verify-session";
        String confirm = "POST /admin/checkout-incidents/{id}/confirm-absence";
        String session = "{\"sessionId\":\"cs_test\"}";
        String supportCase = "{\"stripeSupportCase\":\"case\"}";
        String incident = "/admin/checkout-incidents/" + paymentId();

        error(409, verify, incident + "/verify-session", ADMIN, session);
        error(409, confirm, incident + "/confirm-absence", ADMIN, supportCase);
        error(404, verify, "/admin/checkout-incidents/" + MISSING_ID + "/verify-session", ADMIN, session);
        error(404, confirm, "/admin/checkout-incidents/" + MISSING_ID + "/confirm-absence", ADMIN, supportCase);
        error(404, "GET /admin/checkout-incidents/{id}", "/admin/checkout-incidents/" + MISSING_ID, ADMIN, null);

        jdbc.update("""
                UPDATE payment SET checkout_hold_until = '2026-01-15 12:00:00', checkout_review_due_at = '2026-01-15 13:00:00'
                """);
        error(502, verify, incident + "/verify-session", ADMIN, session);
        STRIPE.stubFor(any(anyUrl()).willReturn(notFound()));
        error(400, verify, incident + "/verify-session", ADMIN, session);
    }

    @Test
    void latePaymentRefundErrors() throws Exception {
        String operation = "POST /admin/payment-incidents/late-payments/{incidentId}/refund";
        long orderId = queryForNumber("SELECT MAX(id_order) FROM user_order");
        jdbc.update("""
                INSERT INTO audit_logs(actor_email, action, entity_type, entity_id, details)
                SELECT 'SYSTEM', 'PAYMENT_CAPTURE_REQUIRES_REVIEW', 'ORDER', id_order,
                       JSON_OBJECT('paymentId', id_payment, 'paymentIntentId', 'pi_late', 'amount', amount,
                                   'currency', currency, 'orderStatus', 'ANULOWANE', 'previousPaymentStatus', 'WYGASLA')
                FROM payment
                """);
        String incident = "/admin/payment-incidents/late-payments/" + queryForNumber("SELECT MAX(id) FROM audit_logs");

        error(409, operation, incident + "/refund", ADMIN, null);
        error(400, operation, incident + "/refund?unexpected=1", ADMIN, null);
        error(404, operation, "/admin/payment-incidents/late-payments/" + MISSING_ID + "/refund", ADMIN, null);

        jdbc.update("UPDATE user_order SET order_status = 'ANULOWANE' WHERE id_order = ?", orderId);
        jdbc.update("""
                UPDATE payment SET payment_status = 'WYGASLA', stripe_payment_intent_id = 'pi_late',
                                   paid_at = '2026-01-15 12:00:00', late_refund_review_reason = NULL
                """);
        error(502, operation, incident + "/refund", ADMIN, null);
    }

    @Test
    void pendingOnlinePaymentBlocksRescheduling() throws Exception {
        String path = "/admin/appointments/order/" + queryForNumber("SELECT MAX(id_order) FROM user_order") + "/reschedule";

        HttpResponse<String> move = contract.assertError(409, "POST /admin/appointments/{type}/{id}/reschedule", path, ADMIN,
                "{\"newStart\":\"2026-02-06T14:00:00\",\"expectedVersion\":0,\"sendNotification\":false}",
                Map.of("Idempotency-Key", "move"));
        HttpResponse<String> availability = error(409, "GET /admin/appointments/{type}/{id}/reschedule/availability",
                path + "/availability?date=2026-02-06", ADMIN, null);

        assertThat(List.of(move, availability)).allSatisfy(response ->
                assertThat(objectMapper.readTree(response.body()).path("code").asString("")).isEqualTo("PAYMENT_NOT_ELIGIBLE"));
    }

    @Test
    void verifiedWebhookFailsWhenStripeIsUnavailable() throws Exception {
        String payload = "{\"type\":\"refund.updated\",\"data\":{\"object\":{\"id\":\"re_test\"}}}";

        contract.assertError(500, "POST /stripe/webhook", "/stripe/webhook", ANONYMOUS, payload,
                Map.of("Stripe-Signature", signature(payload)));
    }

    @Test
    void onlinePaymentBlocksDeletingTheOrder() throws Exception {
        error(409, "DELETE /orders/{idOrder}",
                "/orders/" + queryForNumber("SELECT MAX(id_order) FROM user_order"), ADMIN, null);
    }

    private HttpResponse<String> error(int status, String operation, String path, ClientCredential credential,
                                       String body) throws IOException, InterruptedException {
        return contract.assertError(status, operation, path, credential, body, Map.of());
    }

    private String signature(String payload) throws GeneralSecurityException {
        long timestamp = clock.instant().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(digest);
    }

    private String token(long paymentId) {
        return paymentLinkTokenService.createToken(paymentId, clock.instant().plus(Duration.ofHours(1)));
    }

    private long paymentId() {
        return queryForNumber("SELECT MAX(id_payment) FROM payment");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
