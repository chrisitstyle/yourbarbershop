package pl.barbershopproject.barbershop.integration.error;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkTokenService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/**
 * Requires rejected order updates, BLIK amounts and refund history filters to keep their messages and to change no
 * data. WireMock replaces Stripe. The clock shows 2026-01-16 13:00 in Europe/Warsaw.
 */
class OrderAndPaymentRejectionHttpIntegrationTest extends BaseIntegrationTest {

    private static final WireMockServer STRIPE = new WireMockServer(options().dynamicPort());
    private static final String CHECKOUT_URL = "https://checkout.stripe.com/c/pay/cs_test_amount";
    private static final String START = "2026-02-05T10:00";
    private static final String OFFER_REQUIRED_MESSAGE = "Offer ID is required";
    private static final String GUEST_EMAIL_MESSAGE = "The existing guest email cannot be removed";
    private static final String BLIK_AMOUNT_MESSAGE =
            "Kwota płatności BLIK musi mieścić się w zakresie 2,00–999 999,99 PLN";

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
    private CacheManager cacheManager;

    @Autowired
    private PaymentLinkTokenService paymentLinkTokenService;

    @MockitoBean
    private EmailSenderService emailSender;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    private final DomainEventRecorder eventRecorder = new DomainEventRecorder();
    private AuditLogAwaiter auditLogAwaiter;
    private HttpApiClient client;
    private ErrorResponseContract contract;
    private long offerId;

    @DynamicPropertySource
    static void stripeProperties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", STRIPE::baseUrl);
    }

    @BeforeEach
    void setUp() throws Exception {
        applicationContext.addApplicationListener(eventRecorder);
        auditLogAwaiter = new AuditLogAwaiter(jdbc, eventRecorder);
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        STRIPE.resetAll();
        STRIPE.stubFor(any(anyUrl()).willReturn(
                okJson("{\"id\":\"cs_test_amount\",\"url\":\"" + CHECKOUT_URL + "\"}")));
    }

    /** Waits for the remaining audit entries, because the next test reuses the same tables and identifiers. */
    @AfterEach
    void tearDown() {
        try {
            auditLogAwaiter.awaitCommittedEntries();
        } finally {
            applicationContext.removeApplicationListener(eventRecorder);
            client.close();
        }
    }

    @AfterAll
    static void stopStripe() {
        STRIPE.stop();
    }

    /** An elapsed start is also invalid, but the offer is checked first. */
    @ParameterizedTest(name = "guest = {0}, start = {1}")
    @CsvSource({"false, 2026-02-05T10:00", "false, 2026-02-05T12:00", "false, 2025-02-05T10:00",
            "true, 2026-02-05T10:00", "true, 2026-02-05T12:00", "true, 2025-02-05T10:00"})
    void updateWithoutTheExistingOfferIsRejected(boolean guest, String start) throws Exception {
        String path = bookedWithCash(guest);

        assertUpdateRejected(guest, path, OFFER_REQUIRED_MESSAGE, guest
                ? guestOrderUpdate(null, start, "\"changed@example.com\"", 0)
                : orderUpdate(null, start, 0));
    }

    @Test
    void existingGuestEmailCannotBeRemoved() throws Exception {
        String path = bookedWithCash(true);

        assertUpdateRejected(true, path, GUEST_EMAIL_MESSAGE, guestOrderUpdate(offerId, START, "null", 0));
        assertUpdateRejected(true, path, GUEST_EMAIL_MESSAGE,
                guestOrderUpdate(offerId, "2026-02-05T12:00", "null", 0));
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void staleVersionIsReportedBeforeAnInvalidUpdate(boolean guest) throws Exception {
        String path = bookedWithCash(guest);

        HttpResponse<String> response = contract.assertError(409, updateOperation(guest), path, ADMIN,
                guest ? guestOrderUpdate(null, START, "null", 7) : orderUpdate(null, START, 7), Map.of());

        assertThat(objectMapper.readTree(response.body()).path("code").asString("")).isEqualTo("APPOINTMENT_STALE");
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void blikBookingBelowTheMinimumIsRejectedAndLeavesTheKeyAvailable(boolean guest) throws Exception {
        setOfferCost("1.99");
        List<Map<String, Object>> initialState = bookingState();
        Cache cache = primedCache(guest);

        HttpResponse<String> rejection = contract.assertError(400, bookingOperation(guest), bookingPath(guest),
                guest ? ANONYMOUS : USER, booking(guest, "BLIK_ONLINE", START), key("amount"));

        assertError(BLIK_AMOUNT_MESSAGE, rejection);
        assertThat(bookingState()).isEqualTo(initialState);
        assertThat(queryForNumber("SELECT COUNT(*) FROM idempotency_request")).isZero();
        assertThat(cache.get("before-rejection", String.class)).isEqualTo("cached");
        STRIPE.verify(0, anyRequestedFor(anyUrl()));
        verifyNoInteractions(emailSender);
        assertCreated(book(guest, "GOTOWKA", START));
        cache.evict("before-rejection");
    }

    /** The catalogue price cannot exceed 999.99. */
    @ParameterizedTest(name = "guest = {0}, {1}, cost = {2}")
    @CsvSource({"false, BLIK_ONLINE, 2.00", "true, BLIK_ONLINE, 2.00", "false, BLIK_ONLINE, 999.99",
            "true, BLIK_ONLINE, 999.99", "false, KARTA_ONLINE, 1.99", "true, KARTA_ONLINE, 1.99"})
    void supportedAmountStartsCheckout(boolean guest, String paymentMethod, String cost) throws Exception {
        setOfferCost(cost);

        HttpResponse<String> booking = book(guest, paymentMethod, START);

        assertCreated(booking);
        assertThat(objectMapper.readTree(booking.body()).path("checkoutUrl").asString("")).isEqualTo(CHECKOUT_URL);
        assertThat(jdbc.queryForObject("SELECT amount FROM payment", BigDecimal.class)).isEqualByComparingTo(cost);
    }

    /** The lead time is checked before the amount, so the client still receives the code of this error. */
    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void insufficientLeadTimeIsReportedBeforeTheAmount(boolean guest) throws Exception {
        setOfferCost("1.99");

        HttpResponse<String> rejection = contract.assertError(400, bookingOperation(guest), bookingPath(guest),
                guest ? ANONYMOUS : USER, booking(guest, "BLIK_ONLINE", "2026-01-16T13:05"), key("amount"));

        assertThat(objectMapper.readTree(rejection.body()).path("code").asString(""))
                .isEqualTo("ONLINE_PAYMENT_UNAVAILABLE");
    }

    /** Stored amounts are checked again when a payment link or a repeated booking rebuilds the Checkout data. */
    @ParameterizedTest(name = "amount = {0}")
    @ValueSource(strings = {"1.99", "1000000.00"})
    void storedUnsupportedAmountIsRejectedWithoutContactingStripe(String amount) throws Exception {
        assertCreated(book(false, "BLIK_ONLINE", START));
        jdbc.update("UPDATE payment SET amount = ?", amount);
        jdbc.update("UPDATE idempotency_request SET amount = ?", amount);
        STRIPE.resetRequests();
        List<Map<String, Object>> initialState = bookingState();

        assertError(BLIK_AMOUNT_MESSAGE, client.send("GET", paymentLink("status"), ANONYMOUS, null, Map.of()));
        assertError(BLIK_AMOUNT_MESSAGE, client.send("POST", paymentLink("checkout"), ANONYMOUS, null, Map.of()));
        assertError(BLIK_AMOUNT_MESSAGE, book(false, "BLIK_ONLINE", START));

        assertThat(bookingState()).isEqualTo(initialState);
        STRIPE.verify(0, anyRequestedFor(anyUrl()));
    }

    @ParameterizedTest(name = "amount = {0}")
    @ValueSource(strings = {"2.00", "999999.99"})
    void storedAmountAtTheLimitIsAccepted(String amount) throws Exception {
        assertCreated(book(false, "BLIK_ONLINE", START));
        jdbc.update("UPDATE payment SET amount = ?", amount);

        HttpResponse<String> status = client.send("GET", paymentLink("status"), ANONYMOUS, null, Map.of());

        assertThat(status.statusCode()).as(status.body()).isEqualTo(200);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            page=-1                          | Numer strony nie może być ujemny
            page=-2147483648                 | Numer strony nie może być ujemny
            size=0                           | Liczba elementów na stronie musi wynosić od 1 do 100
            size=-1                          | Liczba elementów na stronie musi wynosić od 1 do 100
            size=101                         | Liczba elementów na stronie musi wynosić od 1 do 100
            reservationId=0                  | ID rezerwacji musi być większe od zera
            reservationId=-1&status=FAILED   | ID rezerwacji musi być większe od zera
            page=-1&size=0&reservationId=0   | Numer strony nie może być ujemny
            size=0&reservationId=0           | Liczba elementów na stronie musi wynosić od 1 do 100
            """)
    void invalidRefundHistoryFilterIsRejected(String query, String message) throws Exception {
        assertError(message, contract.assertError(400, "GET /admin/refunds", "/admin/refunds?" + query, ADMIN,
                null, Map.of()));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"", "page=0&size=1", "size=100", "reservationId=1",
            "status=SUCCEEDED&reservationId=999999"})
    void validRefundHistoryFilterIsAccepted(String query) throws Exception {
        HttpResponse<String> history = client.send("GET", "/admin/refunds?" + query, ADMIN, null, Map.of());

        assertThat(history.statusCode()).as(history.body()).isEqualTo(200);
    }

    private void assertUpdateRejected(boolean guest, String path, String message, String body) throws Exception {
        List<Map<String, Object>> initialState = bookingState();
        Cache cache = primedCache(guest);

        assertError(message, contract.assertError(400, updateOperation(guest), path, ADMIN, body, Map.of()));

        assertThat(bookingState()).isEqualTo(initialState);
        assertThat(cache.get("before-rejection", String.class)).isEqualTo("cached");
        cache.evict("before-rejection");
        verifyNoInteractions(emailSender);
    }

    /**
     * Waits for the audit entry and the confirmation, which are created asynchronously after the commit.
     *
     * @return path of the created order
     */
    private String bookedWithCash(boolean guest) throws IOException, InterruptedException {
        assertCreated(book(guest, "GOTOWKA", START));
        assertThat(auditLogAwaiter.awaitCommittedEntries()).hasSize(1);
        verify(emailSender, timeout(3000)).sendHtmlEmail(anyString(), anyString(), anyString(), anyString());
        clearInvocations(emailSender);
        return guest
                ? "/guestorders/" + queryForNumber("SELECT MAX(id_guest_order) FROM guest_order")
                : "/orders/" + queryForNumber("SELECT MAX(id_order) FROM user_order");
    }

    private HttpResponse<String> book(boolean guest, String paymentMethod, String start)
            throws IOException, InterruptedException {
        return client.send("POST", bookingPath(guest), guest ? ANONYMOUS : USER,
                booking(guest, paymentMethod, start), key("amount"));
    }

    private static String bookingPath(boolean guest) {
        return guest ? "/guestorders" : "/orders";
    }

    private static String bookingOperation(boolean guest) {
        return "POST " + bookingPath(guest);
    }

    private static String updateOperation(boolean guest) {
        return guest ? "PUT /guestorders/{idGuestOrder}" : "PUT /orders/{idOrder}";
    }

    private String booking(boolean guest, String paymentMethod, String start) {
        String contact = guest ? """
                "firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"anna@example.com",""" : "";
        return """
                {%s"idOffer":%d,"visitDate":"%s","paymentMethod":"%s"}"""
                .formatted(contact, offerId, start, paymentMethod);
    }

    private static String orderUpdate(Long selectedOfferId, String start, long expectedVersion) {
        return """
                {"idOffer":%d,"visitDate":"%s","orderStatus":"ZREALIZOWANE","expectedVersion":%d}"""
                .formatted(selectedOfferId, start, expectedVersion);
    }

    private static String guestOrderUpdate(Long selectedOfferId, String start, String emailJson, long expectedVersion) {
        return """
                {"firstname":"Changed","lastname":"Changed","phonenumber":"600700800","email":%s,"idOffer":%d,\
                "visitDate":"%s","orderStatus":"NOWE","expectedVersion":%d}"""
                .formatted(emailJson, selectedOfferId, start, expectedVersion);
    }

    private static Map<String, String> key(String value) {
        return Map.of("Idempotency-Key", value);
    }

    private String paymentLink(String action) {
        String token = paymentLinkTokenService.createToken(queryForNumber("SELECT MAX(id_payment) FROM payment"),
                clock.instant().plus(Duration.ofHours(1)));
        return "/payments/link/" + token + "/" + action;
    }

    private void setOfferCost(String cost) {
        jdbc.update("UPDATE offer SET cost = ? WHERE id_offer = ?", cost, offerId);
    }

    private Cache primedCache(boolean guest) {
        Cache cache = Objects.requireNonNull(cacheManager.getCache(guest ? "guestOrders" : "orders"));
        cache.put("before-rejection", "cached");
        await().untilAsserted(() ->
                assertThat(cache.get("before-rejection", String.class)).isEqualTo("cached"));
        return cache;
    }

    private static void assertCreated(HttpResponse<String> booking) {
        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
    }

    private void assertError(String message, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
        assertThat(error.path("message").asString(null)).isEqualTo(message);
        assertThat(error.path("status").asString(null)).isEqualTo("BAD_REQUEST");
    }

    /** Row checksums of every table that a booking or its update changes, except for the idempotency keys. */
    private List<Map<String, Object>> bookingState() {
        auditLogAwaiter.awaitCommittedEntries();
        return jdbc.queryForList(
                "CHECKSUM TABLE user_order, guest_order, payment, payment_refund, appointment_slot, audit_logs");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
