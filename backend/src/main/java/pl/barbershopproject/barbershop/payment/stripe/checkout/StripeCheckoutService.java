package pl.barbershopproject.barbershop.payment.stripe.checkout;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutPost;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

@Service
@Transactional(propagation = Propagation.NEVER)
public class StripeCheckoutService {

    private static final String IDEMPOTENCY_KEY_PREFIX = "checkout-session-payment-";

    private static final String CHECKOUT_SESSION_ERROR =
            "Stripe nie zwrócił identyfikatora albo adresu Checkout Session";

    private final CheckoutAttemptStore attempts;
    private final Clock clock;
    private final RestClient restClient;
    private final String successUrl;
    private final String cancelUrl;

    public StripeCheckoutService(
            RestClient.Builder restClientBuilder,
            StripeProperties stripeProperties, CheckoutAttemptStore attempts, Clock clock
    ) {
        this.attempts = attempts;
        this.clock = clock;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var transport = new JdkClientHttpRequestFactory(http);
        transport.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = restClientBuilder
                .requestFactory(transport)
                .baseUrl(stripeProperties.apiBaseUrl().toString())
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + stripeProperties.secretKey())
                .build();

        this.successUrl = stripeProperties.successUrl();
        this.cancelUrl = stripeProperties.cancelUrl();
    }

    public StripeCheckoutSessionResponse createCheckoutSession(
            PaymentCheckoutRequest request) {
        Objects.requireNonNull(
                request,
                "PaymentCheckoutRequest nie może być null");

        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();

        body.add("mode", "payment");
        body.add("payment_method_types[0]", request.paymentMethod().stripeCheckoutType());
        body.add("success_url", successUrl);
        body.add("cancel_url", cancelUrl);

        body.add("line_items[0][quantity]", "1");

        body.add(
                "line_items[0][price_data][currency]",
                request.currency().toLowerCase(Locale.ROOT));

        BigDecimal checkoutAmount = request.amount()
                .setScale(PaymentAmountConverter.PLN_FRACTION_DIGITS, RoundingMode.HALF_UP);
        body.add(
                "line_items[0][price_data][unit_amount]",
                Long.toString(PaymentAmountConverter.toMinorUnits(checkoutAmount, request.currency())));

        body.add(
                "line_items[0][price_data][product_data][name]",
                request.productName());

        String paymentId = request.paymentId().toString();

        body.add(
                "metadata[paymentId]",
                paymentId);

        body.add(
                "payment_intent_data[metadata][paymentId]",
                paymentId);

        String idempotencyKey = IDEMPOTENCY_KEY_PREFIX
                + request.stripeCheckoutIdempotencyKey();

        var start = attempts.begin(request.paymentId(), idempotencyKey, body.toSingleValueMap());
        if (start.existingSessionId() != null) {
            String id = start.existingSessionId();
            return new StripeCheckoutSessionResponse(id, retrieveCheckoutSession(id).payableUrl(id, clock.instant()));
        }
        return submit(start.post());
    }

    public StripeCheckoutSessionResponse submit(CheckoutPost post) {
        if (!post.canReplay(clock.instant())) {
            throw new IllegalStateException("Stripe idempotency window elapsed");
        }
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        post.parameters().forEach(body::add);
        JsonNode response = restClient.post()
                .uri("/v1/checkout/sessions")
                .header(
                        ApplicationHttpHeaders.IDEMPOTENCY_KEY,
                        post.key())
                .contentType(
                        MediaType.APPLICATION_FORM_URLENCODED)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        return mapResponse(response);
    }

    public StripeCheckoutSessionDetails retrieveCheckoutSession(
            String sessionId
    ) {
        String requiredSessionId = Objects.requireNonNull(
                sessionId,
                "Stripe Checkout session ID nie może być null");

        if (requiredSessionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Stripe Checkout session ID nie może być pusty");
        }

        return mapSessionDetails(fetch(requiredSessionId));
    }

    public JsonNode fetch(String requiredSessionId) {
        return restClient.get()
                .uri(
                        "/v1/checkout/sessions/{sessionId}",
                        requiredSessionId
                )
                .retrieve()
                .body(JsonNode.class);
    }

    public void expire(String sessionId) {
        restClient.post().uri("/v1/checkout/sessions/{id}/expire", sessionId)
                .retrieve().toBodilessEntity();
    }

    private StripeCheckoutSessionResponse mapResponse(
            JsonNode response
    ) {
        if (response == null) {
            throw new IllegalStateException(
                    CHECKOUT_SESSION_ERROR
            );
        }

        String sessionId = response.path("id").asString(null);
        String checkoutUrl = response.path("url").asString(null);

        if (sessionId == null
                || sessionId.isBlank()
                || checkoutUrl == null
                || checkoutUrl.isBlank()) {
            throw new IllegalStateException(CHECKOUT_SESSION_ERROR);
        }

        return new StripeCheckoutSessionResponse(
                sessionId,
                checkoutUrl
        );
    }

    private StripeCheckoutSessionDetails mapSessionDetails(
            JsonNode response
    ) {
        if (response == null) {
            throw new IllegalStateException(
                    "Stripe nie zwrócił Checkout Session");
        }

        String sessionId = response.path("id").asString(null);
        String status = response.path("status").asString(null);
        String paymentStatus = response
                .path("payment_status")
                .asString(null);

        long expiresAt = response
                .path("expires_at")
                .asLong(0);

        if (sessionId == null
                || sessionId.isBlank()
                || status == null
                || status.isBlank()
                || paymentStatus == null
                || paymentStatus.isBlank()
                || expiresAt <= 0) {
            throw new IllegalStateException(
                    "Stripe zwrócił niekompletną Checkout Session");
        }

        String checkoutUrl = response
                .path("url")
                .asString(null);

        return new StripeCheckoutSessionDetails(
                sessionId,
                StripeCheckoutSessionStatus.from(status),
                paymentStatus,
                checkoutUrl,
                Instant.ofEpochSecond(expiresAt)
        );
    }
}
