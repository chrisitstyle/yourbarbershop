package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.client.ResourceAccessException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/**
 * Confirms that errors handled by the servlet container keep their status instead of becoming an empty 401,
 * and that their bodies contain no diagnostics or submitted data.
 */
class ErrorDispatchHttpIntegrationTest extends BaseIntegrationTest {

    private static final String SUBMITTED_SECRET = "submitted-secret-value";
    private static final String MALFORMED_JSON = "{\"email\":\"private.person@example.com\",\"password\":\""
            + SUBMITTED_SECRET;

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
    void openClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @ParameterizedTest(name = "{1} {2} as {0}")
    @CsvSource({
            "ANONYMOUS, POST, /register",
            "ANONYMOUS, POST, /login",
            "ANONYMOUS, POST, /login/email-code/request",
            "ANONYMOUS, POST, /login/email-code/verify",
            "ANONYMOUS, POST, /forgot-password",
            "ANONYMOUS, POST, /reset-password",
            "ANONYMOUS, POST, /guestorders",
            "USER, POST, /orders",
            "ADMIN, PUT, /orders/999999",
            "ADMIN, PUT, /guestorders/999999",
            "ADMIN, POST, /users",
            "ADMIN, PUT, /users/999999",
            "ADMIN, POST, /offers",
            "ADMIN, PUT, /offers/999999",
            "ADMIN, POST, /send-email",
            "ADMIN, POST, /admin/checkout-incidents/999999/verify-session",
            "ADMIN, POST, /admin/checkout-incidents/999999/confirm-absence",
            "ADMIN, POST, /admin/appointments/order/999999/reschedule"
    })
    void malformedJsonIsABadRequest(ClientCredential credential, String method, String path) throws Exception {
        HttpResponse<String> response = client.send(method, path, credential, MALFORMED_JSON,
                Map.of("Idempotency-Key", "malformed-json"));

        assertContainerError(response, 400);
    }

    @ParameterizedTest(name = "{1} {2} as {0}")
    @CsvSource({
            "ANONYMOUS, GET, /appointments/availability",
            "ANONYMOUS, GET, /appointments/availability/monthly",
            "ANONYMOUS, POST, /stripe/webhook",
            "ADMIN, GET, /admin/appointments/availability",
            "ADMIN, GET, /admin/appointments/calendar",
            "ADMIN, POST, /admin/orders/999999/cancel",
            "ADMIN, POST, /admin/guest-orders/999999/cancel"
    })
    void missingParameterOrBodyIsABadRequest(ClientCredential credential, String method, String path)
            throws Exception {
        assertContainerError(client.send(method, path, credential, null, Map.of()), 400);
    }

    @ParameterizedTest(name = "{1} as {0}")
    @CsvSource(delimiter = '|', value = {
            "ANONYMOUS | /guestorders | {\"firstname\":\"Anna\",\"lastname\":\"Nowak\",\"phonenumber\":\"500600700\","
                    + "\"email\":\"anna@example.com\",\"idOffer\":1,\"visitDate\":\"2026-02-05T10:00:00\","
                    + "\"paymentMethod\":\"GOTOWKA\"}",
            "USER | /orders | {\"idOffer\":1,\"visitDate\":\"2026-02-05T10:00:00\",\"paymentMethod\":\"GOTOWKA\"}",
            "ADMIN | /admin/appointments | {\"offerId\":1,\"start\":\"2026-02-05T10:00:00\","
                    + "\"sendConfirmation\":false,\"customer\":{\"type\":\"GUEST\",\"firstName\":\"Anna\","
                    + "\"lastName\":\"Nowak\",\"phone\":\"500600700\"}}",
            "ADMIN | /admin/appointments/order/999999/reschedule | {\"newStart\":\"2026-02-05T10:00:00\","
                    + "\"expectedVersion\":0,\"sendNotification\":false}"
    })
    void missingIdempotencyKeyIsABadRequest(ClientCredential credential, String path, String body) throws Exception {
        assertContainerError(client.send("POST", path, credential, body, Map.of()), 400);
    }

    @Test
    void missingIncidentAndUnknownPathAreNotFoundForAnAdministrator() throws Exception {
        assertContainerError(client.send("GET", "/admin/checkout-incidents/999999", ClientCredential.ADMIN,
                null, Map.of()), 404);
        assertContainerError(client.send("GET", "/admin/unknown", ClientCredential.ADMIN, null, Map.of()), 404);
    }

    @Test
    void unsupportedMethodAndMediaTypeKeepTheirStatus() throws Exception {
        assertContainerError(client.send("DELETE", "/offers", ClientCredential.ADMIN, null, Map.of()), 405);
        assertContainerError(client.send("POST", "/offers", ClientCredential.ADMIN, "text",
                Map.of(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)), 415);
        assertThat(client.send("GET", "/offers", ClientCredential.ANONYMOUS, null,
                Map.of(HttpHeaders.ACCEPT, MediaType.APPLICATION_XML_VALUE)).statusCode()).isEqualTo(406);
    }

    @Test
    void databaseFailureIsAnInternalErrorWithoutSqlDetails() throws Exception {
        String body = """
                {"firstname":"%s","lastname":"Private","email":"private.person@example.com",
                 "password":"%s","role":"USER"}
                """.formatted("x".repeat(300), SUBMITTED_SECRET);

        assertContainerError(client.send("POST", "/users", ClientCredential.ADMIN, body, Map.of()), 500);
    }

    @Test
    void providerFailureIsAnInternalErrorWithoutProviderDetails() throws Exception {
        doThrow(new ResourceAccessException("I/O error on https://provider.test?secret=" + SUBMITTED_SECRET))
                .when(captchaService).verify(anyString());
        String body = """
                {"firstname":"Anna","lastname":"Private","email":"private.person@example.com",
                 "password":"Secret password 123","captchaToken":"%s"}
                """.formatted(SUBMITTED_SECRET);

        assertContainerError(client.send("POST", "/register", ClientCredential.ANONYMOUS, body, Map.of()), 500);
    }

    @Test
    void queryParametersCannotEnableDiagnostics() throws Exception {
        HttpResponse<String> response = client.send("POST",
                "/login?trace=true&message=true&errors=true&exception=true&path=true", ClientCredential.ANONYMOUS,
                MALFORMED_JSON, Map.of());

        assertContainerError(response, 400);
    }

    @Test
    void browserErrorPageContainsNoDiagnosticsOrSubmittedData() throws Exception {
        HttpResponse<String> response = client.send("POST", "/login", ClientCredential.ANONYMOUS, MALFORMED_JSON,
                Map.of(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE));

        assertThat(response.statusCode()).isEqualTo(400);
        assertNoSensitiveContent(response.body());
    }

    @Test
    void errorResponseStaysReadableForTheTrustedFrontend() throws Exception {
        HttpResponse<String> response = client.send("POST", "/login", ClientCredential.ANONYMOUS, MALFORMED_JSON,
                Map.of());

        assertThat(response.headers().firstValue(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .contains(HttpApiClient.TRUSTED_ORIGIN);
        assertThat(response.headers().firstValue(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).contains("true");
    }

    @ParameterizedTest
    @EnumSource(value = ClientCredential.class, names = {"ANONYMOUS", "INVALID_JWT"})
    void directErrorRequestStillRequiresAuthentication(ClientCredential credential) throws Exception {
        for (String method : new String[]{"GET", "POST"}) {
            assertThat(client.send(method, "/error", credential, null, Map.of()).statusCode())
                    .as(method).isEqualTo(401);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ClientCredential.class, names = {"USER", "ADMIN"})
    void directErrorRequestRevealsNothingToSignedInClients(ClientCredential credential) throws Exception {
        HttpResponse<String> response = client.send("GET", "/error?trace=true&message=true", credential,
                null, Map.of());

        assertThat(response.statusCode()).isEqualTo(500);
        assertNoSensitiveContent(response.body());
    }

    @Test
    void genuineAuthenticationAndAccessFailuresKeepTheirStatus() throws Exception {
        assertContainerError(client.send("GET", "/users", ClientCredential.INVALID_JWT, null, Map.of()), 401);
        HttpResponse<String> anonymous = client.send("GET", "/users", ClientCredential.ANONYMOUS, null, Map.of());
        HttpResponse<String> customer = client.send("GET", "/users", ClientCredential.USER, null, Map.of());

        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(anonymous.body()).isEmpty();
        assertThat(customer.statusCode()).isEqualTo(403);
        assertThat(customer.body()).isEmpty();
    }

    @Test
    void unknownPathIsNotRevealedToAnonymousClients() throws Exception {
        HttpResponse<String> response = client.send("GET", "/unknown", ClientCredential.ANONYMOUS, null, Map.of());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).isEmpty();
    }

    /** Test resources shadow the runtime file, so the deployed setting is read from its source. */
    @Test
    void runtimeConfigurationOmitsTheRequestPath() throws IOException {
        Properties runtime = new Properties();
        try (InputStream input = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            runtime.load(input);
        }

        assertThat(runtime.getProperty("spring.web.error.include-path")).isEqualTo("never");
    }

    private void assertContainerError(HttpResponse<String> response, int expectedStatus) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("timestamp", "status", "error");
        assertThat(error.get("status").asInt()).isEqualTo(expectedStatus);
        assertNoSensitiveContent(response.body());
    }

    private static void assertNoSensitiveContent(String body) {
        assertThat(body).doesNotContainIgnoringCase("exception", "stacktrace", "java.", "org.springframework",
                "sql", "insert into", "provider.test", SUBMITTED_SECRET, "private.person@example.com", "Bearer");
    }
}
