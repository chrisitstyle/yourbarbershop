package pl.barbershopproject.barbershop.integration.error;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkTokenService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/** Covers a Stripe outage after the booking is saved, including safe retries with the same key. */
class StripeFailureHttpIntegrationTest extends BaseIntegrationTest {

    private static final String PROVIDER_DETAIL = "provider-private-detail";
    private static final String CHECKOUT_URL = "https://checkout.stripe.test/session";
    private static final WireMockServer STRIPE = new WireMockServer(options().dynamicPort());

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
    private PaymentLinkTokenService paymentLinkTokenService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpApiClient client;

    @DynamicPropertySource
    static void stripeProperties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", STRIPE::baseUrl);
    }

    @BeforeEach
    void startOutage() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        STRIPE.resetAll();
        STRIPE.stubFor(post(urlEqualTo("/v1/checkout/sessions")).willReturn(serverError()
                .withBody("{\"error\":{\"message\":\"" + PROVIDER_DETAIL + "\"}}")));
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @AfterAll
    static void stopStripe() {
        STRIPE.stop();
    }

    @ParameterizedTest
    @EnumSource(value = ClientCredential.class, names = {"ANONYMOUS", "USER"})
    void outageIsAnInternalErrorAndRetriesKeepASingleBooking(ClientCredential credential) throws Exception {
        assertInternalError(book(credential, "10:00"));
        assertSingleBooking();
        assertInternalError(book(credential, "10:00"));
        assertSingleBooking();
        assertThat(book(credential, "12:00").statusCode()).isEqualTo(409);
        assertSingleBooking();

        STRIPE.stubFor(post(urlEqualTo("/v1/checkout/sessions")).willReturn(okJson(
                "{\"id\":\"cs_recovered\",\"url\":\"" + CHECKOUT_URL + "\"}")));
        HttpResponse<String> recovered = book(credential, "10:00");

        assertThat(recovered.statusCode()).isEqualTo(201);
        assertThat(objectMapper.readTree(recovered.body()).get("checkoutUrl").asString()).isEqualTo(CHECKOUT_URL);
        assertSingleBooking();
    }

    @Test
    void paymentLinkOutageDoesNotEchoTheLinkToken() throws Exception {
        assertInternalError(book(ClientCredential.USER, "10:00"));
        String token = paymentLinkTokenService.createToken(paymentId(), clock.instant().plus(Duration.ofHours(1)));

        HttpResponse<String> response = client.send("POST", "/payments/link/" + token + "/checkout",
                ClientCredential.ANONYMOUS, null, Map.of());

        assertInternalError(response);
        assertThat(response.body()).doesNotContain(token);
    }

    @Test
    void paymentWithoutAnOpenIncidentIsAConflict() throws Exception {
        assertInternalError(book(ClientCredential.USER, "10:00"));
        String incident = "/admin/checkout-incidents/" + paymentId();

        HttpResponse<String> verification = client.send("POST", incident + "/verify-session",
                ClientCredential.ADMIN, "{\"sessionId\":\"cs_test\"}", Map.of());
        HttpResponse<String> confirmation = client.send("POST", incident + "/confirm-absence",
                ClientCredential.ADMIN, "{\"stripeSupportCase\":\"private-case\"}", Map.of());

        assertContainerError(verification, 409);
        assertContainerError(confirmation, 409);
    }

    private HttpResponse<String> book(ClientCredential credential, String time) throws Exception {
        long offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        String visit = "\"idOffer\":%d,\"visitDate\":\"2026-02-05T%s:00\",\"paymentMethod\":\"KARTA_ONLINE\""
                .formatted(offerId, time);
        Map<String, String> headers = Map.of("Idempotency-Key", "stripe-outage");
        if (credential == ClientCredential.USER) {
            return client.send("POST", "/orders", credential, "{" + visit + "}", headers);
        }
        return client.send("POST", "/guestorders", credential, """
                {"firstname":"Anna","lastname":"Private","phonenumber":"500600700",
                 "email":"private.person@example.com",%s}
                """.formatted(visit), headers);
    }

    private void assertSingleBooking() {
        assertThat(queryForNumber("SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)"))
                .isEqualTo(1);
        assertThat(queryForNumber("SELECT COUNT(*) FROM payment")).isEqualTo(1);
        assertThat(queryForNumber("SELECT COUNT(*) FROM idempotency_request")).isEqualTo(1);
    }

    private void assertInternalError(HttpResponse<String> response) {
        assertContainerError(response, 500);
    }

    private void assertContainerError(HttpResponse<String> response, int expectedStatus) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("timestamp", "status", "error");
        assertThat(response.body()).doesNotContainIgnoringCase(PROVIDER_DETAIL, "stripe", "exception", "private");
    }

    private long paymentId() {
        return queryForNumber("SELECT MAX(id_payment) FROM payment");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
