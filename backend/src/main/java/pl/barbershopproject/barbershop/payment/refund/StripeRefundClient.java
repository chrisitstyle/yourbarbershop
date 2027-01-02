package pl.barbershopproject.barbershop.payment.refund;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Handles HTTP communication with Stripe for payment refunds.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class StripeRefundClient {

    private final RestClient stripeRestClient;

    public StripeRefundClient(
            RestClient.Builder restClientBuilder,
            StripeProperties stripeProperties
    ) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.stripeRestClient = restClientBuilder
                .requestFactory(factory)
                .baseUrl(stripeProperties.apiBaseUrl().toString())
                .defaultHeader(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer " + stripeProperties.secretKey())
                .build();
    }

    public StripePaymentIntentResponse retrievePaymentIntent(
            String paymentIntentId
    ) {
        return stripeRestClient.get()
                .uri("/v1/payment_intents/{paymentIntentId}", paymentIntentId)
                .retrieve()
                .body(StripePaymentIntentResponse.class);
    }

    public JsonNode retrieveCapturedIntent(String id) {
        return stripeRestClient.get().uri(uri -> uri.path("/v1/payment_intents/{id}")
                .queryParam("expand[]", "latest_charge").build(id)).retrieve().body(JsonNode.class);
    }

    public StripeRefundResponse createFullRefund(
            String paymentIntentId,
            long amountInMinorUnits,
            String idempotencyKey,
            Long refundId
    ) {
        MultiValueMap<String, String> requestBody = new LinkedMultiValueMap<>();

        requestBody.add("payment_intent", paymentIntentId);
        requestBody.add("amount", Long.toString(amountInMinorUnits));
        requestBody.add("metadata[payment_refund_id]", refundId.toString());

        return stripeRestClient.post()
                .uri("/v1/refunds")
                .header(ApplicationHttpHeaders.IDEMPOTENCY_KEY, idempotencyKey)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(requestBody)
                .retrieve()
                .body(StripeRefundResponse.class);
    }

    public StripeRefundResponse retrieveRefund(String stripeRefundId) {
        return stripeRestClient.get()
                .uri("/v1/refunds/{refundId}", stripeRefundId)
                .retrieve()
                .body(StripeRefundResponse.class);
    }


    public StripeRefundListResponse listRefundsForPaymentIntent(
            String paymentIntentId,
            String startingAfterRefundId
    ) {
        return stripeRestClient.get()
                .uri(uriBuilder -> {
                    UriBuilder refundUriBuilder = uriBuilder
                            .path("/v1/refunds")
                            .queryParam("payment_intent", paymentIntentId)
                            .queryParam("limit", 100);

                    if (startingAfterRefundId != null) {
                        refundUriBuilder.queryParam(
                                "starting_after",
                                startingAfterRefundId);
                    }

                    return refundUriBuilder.build();
                })
                .retrieve()
                .body(StripeRefundListResponse.class);
    }

    public record StripeRefundListResponse(
            List<StripeRefundResponse> data,
            @JsonProperty("has_more") Boolean hasMore
    ) {
    }


    public record StripePaymentIntentResponse(
            String id,
            String status,
            @JsonProperty("amount_received")
            long amountReceived,
            String currency) { }

    public record StripeRefundResponse(
            String id,
            String status,
            long amount,
            String currency,
            @JsonProperty("payment_intent")
            String paymentIntentId,
            @JsonProperty("failure_reason")
            String failureReason,
            Map<String, String> metadata, String charge) {
        public StripeRefundResponse(String id, String status, long amount, String currency, String paymentIntentId,
                                   String failureReason, Map<String, String> metadata) {
            this(id, status, amount, currency, paymentIntentId, failureReason, metadata, null);
        }
    }
}
