package pl.barbershopproject.barbershop.payment.stripe.checkout;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutPost;
import pl.barbershopproject.barbershop.payment.exception.UnsupportedPaymentAmountException;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripeCheckoutServiceTest {

    private static final String STRIPE_CHECKOUT_IDEMPOTENCY_KEY = "550e8400-e29b-41d4-a716-446655440000";

    private static final String IDEMPOTENCY_KEY = "checkout-session-payment-" + STRIPE_CHECKOUT_IDEMPOTENCY_KEY;
    private static final String CHECKOUT_ENDPOINT = "/v1/checkout/sessions";
    private static final String SECRET_KEY = "sk_test_123";
    private static final String SESSION_ID = "cs_test_123";
    private static final String CHECKOUT_URL = "https://checkout.stripe.com/c/pay/cs_test_123";
    private static final String SUCCESS_URL = "http://localhost:3000/payment/success";
    private static final String CANCEL_URL = "http://localhost:3000/payment/cancel";
    private static final String SESSION_ENDPOINT = "/v1/checkout/sessions/" + SESSION_ID;

    private WireMockServer stripeMock;
    private StripeCheckoutService stripeCheckoutService;

    @BeforeEach
    void setUp() {
        stripeMock = new WireMockServer(options().dynamicPort());
        stripeMock.start();

        Clock clock = Clock.fixed(Instant.parse("2026-01-16T12:00:00Z"), ZoneOffset.UTC);
        var attempts = Mockito.mock(CheckoutAttemptStore.class);
        Mockito.when(attempts.begin(ArgumentMatchers.anyLong(), ArgumentMatchers.anyString(),
                ArgumentMatchers.anyMap())).thenAnswer(call ->
                new CheckoutAttemptStore.Start(
                        new CheckoutPost(call.getArgument(1),
                                call.getArgument(2), clock.instant()), null));
        stripeCheckoutService = new StripeCheckoutService(
                RestClient.builder(),
                new StripeProperties(URI.create(stripeMock.baseUrl()), SECRET_KEY, "whsec_test_checkout", "PLN", SUCCESS_URL, CANCEL_URL), attempts, clock);
    }

    @AfterEach
    void tearDown() {
        stripeMock.stop();
    }

    @ParameterizedTest
    @CsvSource({"80.00, 8000", "49.99, 4999", "10.001, 1000", "10.005, 1001"})
    void shouldCreateStripeCheckoutSession(BigDecimal amount, String expectedUnitAmount) {
        stubSuccessfulCheckoutResponse();

        PaymentCheckoutRequest request = createCheckoutRequest(amount, "pLn");

        StripeCheckoutSessionResponse response =
                stripeCheckoutService.createCheckoutSession(request);

        assertThat(response.sessionId()).isEqualTo(SESSION_ID);
        assertThat(response.checkoutUrl()).isEqualTo(CHECKOUT_URL);

        verifyCheckoutRequest(expectedUnitAmount, "card");
    }

    @ParameterizedTest
    @CsvSource({"2.00, 200", "999999.99, 99999999"})
    void shouldCreateBlikCheckoutAtAmountLimits(BigDecimal amount, String expectedMinorUnits) {
        stubSuccessfulCheckoutResponse();
        stripeCheckoutService.createCheckoutSession(createCheckoutRequest(amount, "PLN", PaymentMethod.BLIK_ONLINE));
        verifyCheckoutRequest(expectedMinorUnits, "blik");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.99", "1000000.00"})
    void shouldRejectBlikAmountOutsideTheLimits(BigDecimal amount) {
        assertThatThrownBy(() -> createCheckoutRequest(amount, "PLN", PaymentMethod.BLIK_ONLINE))
                .isInstanceOf(UnsupportedPaymentAmountException.class);
        stripeMock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void shouldRejectBlikInUnsupportedCurrency() {
        BigDecimal supportedAmount = new BigDecimal("80.00");

        assertThatThrownBy(() -> createCheckoutRequest(supportedAmount, "EUR", PaymentMethod.BLIK_ONLINE))
                .isInstanceOf(IllegalArgumentException.class);
        stripeMock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void shouldRejectCheckoutInUnsupportedCurrencyBeforeContactingStripe() {
        assertThatThrownBy(() -> createCheckoutRequest(BigDecimal.ONE, "EUR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only PLN is supported");
        stripeMock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void shouldThrowExceptionWhenStripeReturnsServerError() {
        stubStripeResponse(
                500,
                """
                        {
                          "error": {
                            "message": "Stripe temporary error"
                          }
                        }
                        """
        );

        PaymentCheckoutRequest request = createCheckoutRequest();

        assertThatThrownBy(() -> stripeCheckoutService.createCheckoutSession(request))
                .isInstanceOf(RestClientResponseException.class);
    }

    @Test
    void shouldThrowExceptionWhenStripeDoesNotReturnCheckoutUrl() {
        stubStripeResponse(
                200,
                """
                        {
                          "id": "cs_test_123"
                        }
                        """
        );

        PaymentCheckoutRequest request = createCheckoutRequest();

        assertThatThrownBy(() -> stripeCheckoutService.createCheckoutSession(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stripe nie zwrócił identyfikatora albo adresu Checkout Session");
    }

    @Test
    void shouldThrowExceptionWhenStripeReturnsBlankSessionId() {
        stubStripeResponse(
                200,
                """
                        {
                          "id": "",
                          "url": "https://checkout.stripe.com/c/pay/cs_test_123"
                        }
                        """
        );

        PaymentCheckoutRequest request = createCheckoutRequest();

        assertThatThrownBy(() -> stripeCheckoutService.createCheckoutSession(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stripe nie zwrócił identyfikatora albo adresu Checkout Session");
    }

    @Test
    void shouldThrowExceptionWhenRequestIsNull() {
        assertThatThrownBy(() -> stripeCheckoutService.createCheckoutSession(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("PaymentCheckoutRequest nie może być null");
    }

    private PaymentCheckoutRequest createCheckoutRequest() {
        return createCheckoutRequest(new BigDecimal("80.00"), "PLN");
    }

    private PaymentCheckoutRequest createCheckoutRequest(BigDecimal amount, String currency) {
        return createCheckoutRequest(amount, currency, PaymentMethod.KARTA_ONLINE);
    }

    private PaymentCheckoutRequest createCheckoutRequest(BigDecimal amount, String currency, PaymentMethod method) {
        return new PaymentCheckoutRequest(
                15L,
                method,
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                STRIPE_CHECKOUT_IDEMPOTENCY_KEY,
                amount,
                currency,
                "Strzyżenie");
    }

    private void stubSuccessfulCheckoutResponse() {
        stubStripeResponse(
                200,
                """
                        {
                          "id": "cs_test_123",
                          "url": "https://checkout.stripe.com/c/pay/cs_test_123"
                        }
                        """
        );
    }

    private void stubStripeResponse(int status, String responseBody) {
        stripeMock.stubFor(
                post(urlEqualTo(CHECKOUT_ENDPOINT))
                        .willReturn(
                                aResponse()
                                        .withStatus(status)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(responseBody)
                        )
        );
    }

    private void verifyCheckoutRequest(String expectedUnitAmount, String stripeType) {
        stripeMock.verify(
                postRequestedFor(urlEqualTo(CHECKOUT_ENDPOINT))
                        .withHeader("Authorization", equalTo("Bearer " + SECRET_KEY))
                        .withHeader("Idempotency-Key", equalTo(IDEMPOTENCY_KEY))
                        .withRequestBody(containing("mode=payment"))
                        .withFormParam("payment_method_types[0]", equalTo(stripeType))
                        .withFormParam("payment_method_types[1]", absent())
                        .withRequestBody(containing(
                                "success_url=http%3A%2F%2Flocalhost%3A3000%2Fpayment%2Fsuccess"
                        ))
                        .withRequestBody(containing(
                                "cancel_url=http%3A%2F%2Flocalhost%3A3000%2Fpayment%2Fcancel"))
                        .withRequestBody(containing(
                                "line_items%5B0%5D%5Bquantity%5D=1"))
                        .withRequestBody(containing(
                                "line_items%5B0%5D%5Bprice_data%5D%5Bcurrency%5D=pln"))
                        .withFormParam("line_items[0][price_data][unit_amount]", equalTo(expectedUnitAmount))
                        .withRequestBody(containing(
                                "line_items%5B0%5D%5Bprice_data%5D%5Bproduct_data%5D%5Bname%5D=Strzy%C5%BCenie"))
                        .withRequestBody(containing(
                                "metadata%5BpaymentId%5D=15"))
                        .withRequestBody(containing(
                                "payment_intent_data%5Bmetadata%5D%5BpaymentId%5D=15"))
        );
    }

    @Test
    void shouldRetrieveOpenStripeCheckoutSession() {
        stripeMock.stubFor(
                get(urlEqualTo(SESSION_ENDPOINT))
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
                                                  "id": "cs_test_123",
                                                  "status": "open",
                                                  "payment_status": "unpaid",
                                                  "expires_at": 1786125600,
                                                  "url": "https://checkout.stripe.com/c/pay/cs_test_123"
                                                }
                                                """
                                        )
                        )
        );

        StripeCheckoutSessionDetails result = stripeCheckoutService.retrieveCheckoutSession(
                        SESSION_ID
                );

        assertThat(result.sessionId())
                .isEqualTo(SESSION_ID);

        assertThat(result.status())
                .isEqualTo(StripeCheckoutSessionStatus.OPEN);

        assertThat(result.paymentStatus())
                .isEqualTo("unpaid");

        assertThat(result.checkoutUrl())
                .isEqualTo(CHECKOUT_URL);

        assertThat(result.expiresAt())
                .isEqualTo(
                        Instant.ofEpochSecond(1786125600)
                );

        assertThat(result.isOpen()).isTrue();

        stripeMock.verify(
                getRequestedFor(urlEqualTo(SESSION_ENDPOINT))
                        .withHeader(
                                "Authorization",
                                equalTo("Bearer " + SECRET_KEY)));
    }

    @Test
    void shouldRetrieveExpiredStripeCheckoutSessionWithoutCheckoutUrl() {
        stripeMock.stubFor(
                get(urlEqualTo(SESSION_ENDPOINT))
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
                                                  "id": "cs_test_123",
                                                  "status": "expired",
                                                  "payment_status": "unpaid",
                                                  "expires_at": 1786125600,
                                                  "url": null
                                                }
                                                """
                                        )
                        )
        );

        StripeCheckoutSessionDetails result =
                stripeCheckoutService.retrieveCheckoutSession(
                        SESSION_ID
                );

        assertThat(result.status())
                .isEqualTo(StripeCheckoutSessionStatus.EXPIRED);

        assertThat(result.paymentStatus())
                .isEqualTo("unpaid");

        assertThat(result.checkoutUrl()).isNull();

        assertThat(result.isOpen()).isFalse();
    }

    @Test
    void shouldThrowExceptionWhenCheckoutSessionIdIsBlank() {
        assertThatThrownBy(() -> stripeCheckoutService.retrieveCheckoutSession("   ")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "Stripe Checkout session ID nie może być pusty"
                );
    }
}
