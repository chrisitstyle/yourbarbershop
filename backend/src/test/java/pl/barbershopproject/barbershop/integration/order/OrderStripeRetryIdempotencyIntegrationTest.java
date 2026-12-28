package pl.barbershopproject.barbershop.integration.order;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.Month;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUserPrincipal;

class OrderStripeRetryIdempotencyIntegrationTest extends BaseIntegrationTest {

    private static final String USER_EMAIL = "johndoe@example.com";
    private static final String IDEMPOTENCY_KEY = "order-stripe-retry-idempotency-test-key";

    private static final String CHECKOUT_ENDPOINT = "/v1/checkout/sessions";
    private static final String STRIPE_SCENARIO = "stripe-checkout-retry";
    private static final String CONNECTION_DROPPED = "connection-dropped";
    private static final String STRIPE_SECRET_KEY = "sk_test_integration";

    private static final String SESSION_ID = "cs_test_retry_123";
    private static final String CHECKOUT_URL = "https://checkout.stripe.com/c/pay/cs_test_retry_123";

    private static final LocalDateTime VISIT_DATE =
            LocalDateTime.of(2026, Month.DECEMBER, 22, 12, 0);

    private static final WireMockServer stripeMock =
            new WireMockServer(options().dynamicPort());

    static {
        stripeMock.start();
    }

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private UserRepository userRepository;

    @MockitoSpyBean
    private OrderEvents orderEvents;

    @DynamicPropertySource
    static void configureStripeProperties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", stripeMock::baseUrl);
        registry.add("stripe.secret-key", () -> STRIPE_SECRET_KEY);
        registry.add(
                "stripe.success-url",
                () -> "http://localhost:3000/payment/success");
        registry.add(
                "stripe.cancel-url",
                () -> "http://localhost:3000/payment/cancel");
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        stripeMock.resetAll();
        stubStripeConnectionFailureThenSuccess();
    }

    @AfterAll
    static void tearDown() {
        stripeMock.stop();
    }

    @DisplayName("Should reuse existing order and payment when Stripe checkout is retried after connection failure")
    @ParameterizedTest
    @CsvSource({"KARTA_ONLINE, card", "BLIK_ONLINE, blik"})
    void shouldReuseExistingOrderAndPayment_WhenStripeCheckoutIsRetriedAfterConnectionFailure(String method, String stripeType)
            throws Exception {
        // given
        String token = tokenFor(USER_EMAIL);
        Long offerId = firstOfferId();
        ObjectNode request = createOrderRequest(offerId, VISIT_DATE, method);

        // when then
        assertThatThrownBy(() ->
                mockMvc.perform(post("/orders")
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
        )
                .isInstanceOf(ServletException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);

        assertThat(countOrders()).isEqualTo(1);
        assertThat(countPayments()).isEqualTo(1);
        assertThat(countAppointmentSlots()).isEqualTo(1);
        assertThat(countIdempotencyRequests("RESOURCE_CREATED")).isEqualTo(1);

        Long paymentId = paymentId();
        Long existingOrderId = existingOrderId();

        String stripeCheckoutIdempotencyKey = stripeCheckoutIdempotencyKey(paymentId);

        assertThat(stripeCheckoutIdempotencyKey).isNotBlank();

        assertThat(paymentCheckoutSessionId(paymentId)).isNull();
        assertThat(idempotencyCheckoutUrl()).isNull();

        // when
        MvcResult retryResult = mockMvc.perform(post("/orders")
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentMethod").value(method))
                .andExpect(jsonPath("$.paymentStatus").value("OCZEKUJE_NA_PLATNOSC"))
                .andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT_URL))
                .andReturn();

        // then
        assertThat(orderId(retryResult)).isEqualTo(existingOrderId);

        assertThat(countOrders()).isEqualTo(1);
        assertThat(countPayments()).isEqualTo(1);
        assertThat(countAppointmentSlots()).isEqualTo(1);

        assertThat(countIdempotencyRequests("RESOURCE_CREATED")).isZero();
        assertThat(countIdempotencyRequests("COMPLETED")).isEqualTo(1);

        assertThat(paymentCheckoutSessionId(paymentId)).isEqualTo(SESSION_ID);
        assertThat(idempotencyCheckoutUrl()).isEqualTo(CHECKOUT_URL);

        ObjectNode changedMethod = request.deepCopy().put("paymentMethod",
                "BLIK_ONLINE".equals(method) ? "KARTA_ONLINE" : "BLIK_ONLINE");
        mockMvc.perform(post("/orders")
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changedMethod)))
                .andExpect(status().isConflict());

        assertThat(jdbcTemplate.queryForObject("SELECT payment_method FROM payment WHERE id_payment = ?",
                String.class, paymentId)).isEqualTo(method);

        stripeMock.verify(
                2,
                postRequestedFor(urlEqualTo(CHECKOUT_ENDPOINT))
                        .withFormParam("payment_method_types[0]", equalTo(stripeType))
                        .withHeader(
                                "Authorization",
                                equalTo("Bearer " + STRIPE_SECRET_KEY)
                        )
                        .withHeader(
                                "Idempotency-Key",
                                equalTo("checkout-session-payment-" + stripeCheckoutIdempotencyKey)));

        verify(orderEvents, times(1))
                .created(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"KARTA_ONLINE,card", "BLIK_ONLINE,blik"})
    void databaseDeadlockRetryCreatesExactlyOneStripeCheckout(String method, String stripeType) throws Exception {
        stripeMock.resetAll();
        stripeMock.stubFor(WireMock.post(urlEqualTo(CHECKOUT_ENDPOINT))
                .willReturn(okJson("{\"id\":\"" + SESSION_ID + "\",\"url\":\"" + CHECKOUT_URL + "\"}")));
        var attempts = new AtomicInteger();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(countOrders()).isEqualTo(1);
            assertThat(countPayments()).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(6);
            stripeMock.verify(0, postRequestedFor(urlEqualTo(CHECKOUT_ENDPOINT)));
            if (attempts.incrementAndGet()==1) {
                throw new CannotAcquireLockException("database victim before Checkout",
                        new SQLException("deadlock victim", "40001", 1213));
            }
            return invocation.callRealMethod();
        }).when(orderEvents).created(any(), any());
        var body=createOrderRequest(firstOfferId(), VISIT_DATE, method);
        mockMvc.perform(post("/orders")
                        .header("Authorization", bearer(tokenFor(USER_EMAIL)))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT_URL));
        assertThat(attempts).hasValue(2);
        verify(orderEvents, times(2)).created(any(), any());
        assertThat(countOrders()).isEqualTo(1);
        assertThat(countPayments()).isEqualTo(1);
        assertThat(countIdempotencyRequests("COMPLETED")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(6);
        stripeMock.verify(1, postRequestedFor(urlEqualTo(CHECKOUT_ENDPOINT))
                .withRequestBody(containing("payment_method_types%5B0%5D="+stripeType)));
        assertThat(stripeMock.getAllServeEvents()).hasSize(1);
    }

    private void stubStripeConnectionFailureThenSuccess() {
        stripeMock.stubFor(
                WireMock.post(urlEqualTo(CHECKOUT_ENDPOINT))
                        .inScenario(STRIPE_SCENARIO)
                        .whenScenarioStateIs(Scenario.STARTED)
                        .willSetStateTo(CONNECTION_DROPPED)
                        .willReturn(
                                aResponse()
                                        .withFault(Fault.CONNECTION_RESET_BY_PEER)));

        stripeMock.stubFor(
                WireMock.post(urlEqualTo(CHECKOUT_ENDPOINT))
                        .inScenario(STRIPE_SCENARIO)
                        .whenScenarioStateIs(CONNECTION_DROPPED)
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader(
                                                "Content-Type",
                                                "application/json"
                                        )
                                        .withBody(
                                                """
                                                        {
                                                          "id": "cs_test_retry_123",
                                                          "url": "https://checkout.stripe.com/c/pay/cs_test_retry_123"
                                                        }
                                                        """)));
    }

    private ObjectNode createOrderRequest(
            Long offerId,
            LocalDateTime visitDate, String method
    ) {
        return objectMapper.createObjectNode()
                .put("idOffer", offerId)
                .put("visitDate", visitDate.toString())
                .put("paymentMethod", method);
    }

    private String tokenFor(String email) {
        var user = userRepository.findByEmail(email)
                .orElseThrow();

        return jwtService.generateAccessToken(
                createUserPrincipal(user)
        );
    }

    private Long firstOfferId() {
        return jdbcTemplate.queryForObject(
                "SELECT MIN(id_offer) FROM offer",
                Long.class
        );
    }

    private long orderId(MvcResult result) throws Exception {
        return objectMapper.readTree(
                        result.getResponse().getContentAsString()
                )
                .get("orderId")
                .asLong();
    }

    private Long existingOrderId() {
        return jdbcTemplate.queryForObject(
                """
                        SELECT o.id_order
                        FROM user_order o
                        INNER JOIN user u
                            ON u.id_user = o.id_user
                        WHERE u.email = ?
                          AND o.visit_date = ?
                        """,
                Long.class,
                USER_EMAIL,
                Timestamp.valueOf(VISIT_DATE)
        );
    }

    private Long paymentId() {
        return jdbcTemplate.queryForObject(
                """
                        SELECT p.id_payment
                        FROM payment p
                        INNER JOIN user_order o
                            ON o.id_order = p.id_order
                        INNER JOIN user u
                            ON u.id_user = o.id_user
                        WHERE u.email = ?
                          AND o.visit_date = ?
                        """,
                Long.class,
                USER_EMAIL,
                Timestamp.valueOf(VISIT_DATE)
        );
    }

    private String paymentCheckoutSessionId(Long paymentId) {
        return jdbcTemplate.queryForObject(
                """
                        SELECT stripe_checkout_session_id
                        FROM payment
                        WHERE id_payment = ?
                        """,
                String.class,
                paymentId
        );
    }

    private String idempotencyCheckoutUrl() {
        return jdbcTemplate.queryForObject(
                """
                        SELECT checkout_url
                        FROM idempotency_request
                        WHERE idempotency_key = ?
                        """,
                String.class,
                IDEMPOTENCY_KEY
        );
    }

    private int countOrders() {
        return count(
                """
                        SELECT COUNT(*)
                        FROM user_order o
                        INNER JOIN user u
                            ON u.id_user = o.id_user
                        WHERE u.email = ?
                          AND o.visit_date = ?
                        """,
                USER_EMAIL,
                Timestamp.valueOf(VISIT_DATE)
        );
    }

    private int countPayments() {
        return count(
                """
                        SELECT COUNT(*)
                        FROM payment p
                        INNER JOIN user_order o
                            ON o.id_order = p.id_order
                        INNER JOIN user u
                            ON u.id_user = o.id_user
                        WHERE u.email = ?
                          AND o.visit_date = ?
                        """,
                USER_EMAIL,
                Timestamp.valueOf(VISIT_DATE)
        );
    }

    private int countAppointmentSlots() {
        return count(
                """
                        SELECT COUNT(*)
                        FROM appointment_slot
                        WHERE visit_date = ?
                        """,
                Timestamp.valueOf(VISIT_DATE)
        );
    }

    private int countIdempotencyRequests(String requestStatus) {
        return count(
                """
                        SELECT COUNT(*)
                        FROM idempotency_request
                        WHERE idempotency_key = ?
                          AND status = ?
                        """,
                IDEMPOTENCY_KEY,
                requestStatus
        );
    }

    private int count(String sql, Object... arguments) {
        Integer result = jdbcTemplate.queryForObject(
                sql,
                Integer.class,
                arguments
        );

        return result != null ? result : 0;
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String stripeCheckoutIdempotencyKey(
            Long paymentId
    ) {
        return jdbcTemplate.queryForObject(
                """
                        SELECT stripe_checkout_idempotency_key
                        FROM payment
                        WHERE id_payment = ?
                        """,
                String.class,
                paymentId
        );
    }
}
