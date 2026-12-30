package pl.barbershopproject.barbershop.integration.payment;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Checks the online lead time, committed hold and replay through both public booking endpoints. */
class PaymentDeadlineIntegrationTest extends BaseIntegrationTest {

    private static final String CHECKOUT = "/v1/checkout/sessions";
    private static final String CHECKOUT_URL = "https://checkout.stripe.test/deadline";
    private static final Instant VISIT = Instant.parse("2026-01-16T12:15:00Z");
    private static final WireMockServer stripe = new WireMockServer(options().dynamicPort());

    static {
        stripe.start();
    }

    @DynamicPropertySource
    static void configureCheckout(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", stripe::baseUrl);
        registry.add("application.checkout.hold", () -> "15m");
    }

    @AfterAll
    static void stopStripe() {
        stripe.stop();
    }

    @MockitoSpyBean(name = "fixedClock")
    private Clock paymentClock;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private ObjectMapper json;
    @Autowired private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void prepare() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        stripe.resetAll();
        stripe.stubFor(WireMock.post(CHECKOUT).willReturn(okJson("""
                {"id":"cs_deadline","url":"%s"}
                """.formatted(CHECKOUT_URL))));
    }

    @ParameterizedTest
    @CsvSource({"false,KARTA_ONLINE", "false,BLIK_ONLINE", "true,KARTA_ONLINE", "true,BLIK_ONLINE"})
    void rejectsOneSecondShortWithoutStartingCheckoutOrCommittingAnything(boolean guest, PaymentMethod method)
            throws Exception {
        setTime(VISIT.minusSeconds(899));

        book(guest, method).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.code").value("ONLINE_PAYMENT_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(
                        "Płatność online jest dostępna dla wizyt rezerwowanych z co najmniej 15-minutowym wyprzedzeniem."));

        assertThat(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)
                     + (SELECT COUNT(*) FROM payment) + (SELECT COUNT(*) FROM appointment_slot)
                     + (SELECT COUNT(*) FROM idempotency_request)
                """, Long.class)).isZero();
        assertThat(stripe.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false,KARTA_ONLINE,900", "true,BLIK_ONLINE,900",
            "false,BLIK_ONLINE,901", "true,KARTA_ONLINE,901"})
    void replayInsideTheHoldKeepsTheOriginalDeadline(boolean guest, PaymentMethod method, long leadSeconds)
            throws Exception {
        Instant now = VISIT.minusSeconds(leadSeconds);
        setTime(now);
        String original = book(guest, method).andExpect(status().isCreated())
                .andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT_URL))
                .andReturn().getResponse().getContentAsString();
        assertDeadline(now.plusSeconds(900));

        setTime(VISIT.minusSeconds(60));
        String replay = book(guest, method).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).isEqualTo(original);
        assertDeadline(now.plusSeconds(900));
        stripe.verify(1, postRequestedFor(urlEqualTo(CHECKOUT)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retryAfterLostStripeResponseUsesTheExistingHold(boolean guest) throws Exception {
        setTime(VISIT.minusSeconds(900));
        stripe.stubFor(WireMock.post(CHECKOUT).atPriority(1)
                .inScenario("lost-response").whenScenarioStateIs(Scenario.STARTED).willSetStateTo("retry")
                .willReturn(WireMock.aResponse().withFault(Fault.EMPTY_RESPONSE)));

        assertThatThrownBy(() -> book(guest, PaymentMethod.BLIK_ONLINE))
                .isInstanceOf(ServletException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);
        assertDeadline(VISIT);

        setTime(VISIT.minusSeconds(60));
        book(guest, PaymentMethod.BLIK_ONLINE).andExpect(status().isCreated())
                .andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT_URL));

        assertDeadline(VISIT);
        stripe.verify(2, postRequestedFor(urlEqualTo(CHECKOUT)));
    }

    @ParameterizedTest
    @CsvSource({"false,GOTOWKA", "true,GOTOWKA", "false,KARTA_NA_MIEJSCU", "true,KARTA_NA_MIEJSCU"})
    void onSiteBookingsRemainAvailableOneMinuteBeforeTheVisit(boolean guest, PaymentMethod method) throws Exception {
        setTime(VISIT.minusSeconds(60));

        book(guest, method).andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment WHERE payment_status = 'NIE_WYMAGANA'
                    AND checkout_hold_until IS NULL AND checkout_next_check_at IS NULL
                """, Long.class)).isOne();
        assertThat(stripe.getAllServeEvents()).isEmpty();
    }

    private void assertDeadline(Instant deadline) {
        assertThat(paymentRepository.findAll()).singleElement()
                .extracting(Payment::getCheckoutHoldUntil).isEqualTo(deadline);
    }

    private void setTime(Instant now) {
        doReturn(now).when(paymentClock).instant();
        doReturn(Clock.fixed(now, BUSINESS_ZONE)).when(paymentClock).withZone(BUSINESS_ZONE);
    }

    private ResultActions book(boolean guest, PaymentMethod method) throws Exception {
        Long offerId = jdbc.queryForObject("SELECT MIN(id_offer) FROM offer", Long.class);
        ObjectNode request = json.createObjectNode()
                .put("idOffer", offerId)
                .put("visitDate", "2026-01-16T13:15:00")
                .put("paymentMethod", method.name());

        MockHttpServletRequestBuilder booking = post(guest ? "/guestorders" : "/orders");
        if (guest) {
            request.put("firstname", "Jan").put("lastname", "Kowalski")
                    .put("phonenumber", "500600700").put("email", "guest@example.com");
        } else {
            String email = "johndoe@example.com";
            Long userId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email = ?", Long.class, email);
            UserPrincipal customer = new UserPrincipal(userId, email, "", Role.USER);
            booking.with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                    customer, null, customer.getAuthorities())));
        }

        return mvc.perform(booking.header("Idempotency-Key", "deadline-test")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request)));
    }
}
