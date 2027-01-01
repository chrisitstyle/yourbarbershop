package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Sends rejected webhook signatures. Verification fails before the event is read or Stripe is contacted. */
class StripeWebhookSignatureHttpIntegrationTest extends BaseIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpApiClient client;

    @BeforeEach
    void createClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** {@code NOW} stands for the current timestamp. An empty header value omits the header. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            t=abc,v1=digest                  | Niepoprawny podpis webhooka Stripe
            t=,v1=digest                     | Niepoprawny podpis webhooka Stripe
            t=1.5,v1=digest                  | Niepoprawny podpis webhooka Stripe
            t=99999999999999999999,v1=digest | Niepoprawny podpis webhooka Stripe
            t=NOW,v1=digest                  | Niepoprawny podpis webhooka Stripe
            t=1,v1=digest                    | Webhook Stripe jest zbyt stary
            t=NOW                            | Niepoprawny nagłówek Stripe-Signature
            v1=digest                        | Niepoprawny nagłówek Stripe-Signature
            ''                               | Brakuje nagłówka Stripe-Signature
            """)
    void rejectedSignatureReturnsControlledMessage(String signatureTemplate, String expectedMessage) throws Exception {
        String signature = signatureTemplate.replace("NOW", Long.toString(clock.instant().getEpochSecond()));

        HttpResponse<String> response = client.send("POST", "/stripe/webhook", ClientCredential.ANONYMOUS,
                "{\"type\":\"refund.updated\"}", Map.of("Stripe-Signature", signature, HttpHeaders.ORIGIN, ""));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue("application/json");
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.path("message").asString("")).isEqualTo(expectedMessage);
        assertThat(error.path("status").asString("")).isEqualTo("BAD_REQUEST");
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
    }
}
