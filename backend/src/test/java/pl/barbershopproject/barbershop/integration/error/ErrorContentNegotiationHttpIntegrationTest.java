package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/** Checks that ErrorDTO responses ignore the Accept header, while other error formats keep their own behaviour. */
class ErrorContentNegotiationHttpIntegrationTest extends BaseIntegrationTest {

    private static final String JSON = "application/json";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String MESSAGE = "{\"to\":\"client@example.com\",\"subject\":\"Subject\",\"message\":\"Message\"}";
    private static final String REGISTRATION = """
            {"firstname":"Jan","lastname":"Nowak","email":"johndoe@example.com","password":"Secret password 123",
             "captchaToken":"token"}
            """;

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
    private JavaMailSender mailSender;

    private HttpApiClient client;
    private long offerId;

    @BeforeEach
    void openClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** An empty value sends no Accept header. */
    @ParameterizedTest(name = "Accept: {0}")
    @ValueSource(strings = {"", "*/*", JSON, "text/html", "application/xml", PROBLEM_JSON,
            "text/html, application/json;q=0.5", "application/xml;q=0.9, application/json;q=0.1",
            "text/html, application/json;q=0", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"})
    void errorDtoIsAlwaysJson(String accept) throws Exception {
        doThrow(new MailSendException("private-provider-detail")).when(mailSender).send(any(SimpleMailMessage.class));
        HttpResponse<String> booking = send("POST", "/orders", USER, order("2026-02-05T10:00:00", "GOTOWKA"), "", "first");
        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
        long administratorId = queryForNumber("SELECT id_user FROM user WHERE email = 'admin@test.com'");

        assertError(400, "", send("GET", "/payments/link/invalid/status", ANONYMOUS, null, accept, ""));
        assertError(400, "", send("GET", "/orders?orderStatus=invalid", ADMIN, null, accept, ""));
        assertError(400, "ONLINE_PAYMENT_UNAVAILABLE", send("POST", "/orders", USER,
                order("2026-01-16T13:05:00", "KARTA_ONLINE"), accept, "second"));
        assertError(401, "", send("POST", "/auth/refresh", ANONYMOUS, null, accept, ""));
        assertError(403, "", send("GET", "/users/" + administratorId, USER, null, accept, ""));
        assertError(403, "", send("DELETE", "/users/" + administratorId, ADMIN, null, accept, ""));
        assertError(404, "", send("GET", "/offers/999999", ANONYMOUS, null, accept, ""));
        assertError(409, "APPOINTMENT_SLOT_TAKEN", send("POST", "/orders", USER,
                order("2026-02-05T10:00:00", "GOTOWKA"), accept, "third"));
        assertError(409, "APPOINTMENT_STALE", send("POST", "/admin/orders/"
                + queryForNumber("SELECT MAX(id_order) FROM user_order") + "/cancel?expectedVersion=44", ADMIN, null, accept, ""));
        assertError(409, "", send("POST", "/orders", USER, order("2026-02-05T12:00:00", "GOTOWKA"), accept, "first"));
        assertError(422, "", send("POST", "/register", ANONYMOUS, REGISTRATION, accept, ""));
        assertError(502, "", send("POST", "/send-email", ADMIN, MESSAGE, accept, ""));
    }

    @Test
    void otherErrorFormatsKeepTheirAcceptBehaviour() throws Exception {
        for (String accept : new String[]{"text/html", "application/xml"}) {
            String errorPageType = accept.equals("text/html") ? "text/html;charset=UTF-8" : "";

            assertResponse(400, errorPageType, send("POST", "/login", ANONYMOUS, "{}", accept, ""));
            assertResponse(400, errorPageType, send("POST", "/login", ANONYMOUS, "{", accept, ""));
            assertResponse(400, errorPageType, send("GET", "/appointments/availability?offerId=-1&date=2026-02-05",
                    ANONYMOUS, null, accept, ""));
            assertResponse(404, PROBLEM_JSON, send("GET", "/admin/refunds/999999", ADMIN, null, accept, ""));
            assertResponse(401, "text/plain;charset=UTF-8", send("POST", "/login", ANONYMOUS,
                    "{\"email\":\"johndoe@example.com\",\"password\":\"incorrect\"}", accept, ""));

            HttpResponse<String> roleDenied = send("GET", "/users", USER, null, accept, "");
            assertResponse(403, "", roleDenied);
            assertThat(roleDenied.body()).isEmpty();
        }
    }

    private void assertError(int status, String code, HttpResponse<String> response) {
        assertResponse(status, JSON, response);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrderElementsOf(code.isEmpty()
                ? List.of("message", "status", "timestamp") : List.of("message", "status", "timestamp", "code"));
        assertThat(error.path("code").asString("")).isEqualTo(code);
        assertThat(error.get("message").asString()).isNotBlank().doesNotContain("private-provider-detail");
        assertThat(error.get("timestamp").asString()).isEqualTo("2026-01-16T13:00:00");
    }

    private static void assertResponse(int status, String contentType, HttpResponse<String> response) {
        assertThat(response.statusCode()).as("%s: %s", response.uri().getPath(), response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .as(response.uri().getPath()).isEqualTo(contentType);
    }

    private HttpResponse<String> send(String method, String path, ClientCredential credential, String body,
                                      String accept, String idempotencyKey) throws Exception {
        return client.send(method, path, credential, body,
                Map.of(HttpHeaders.ACCEPT, accept, "Idempotency-Key", idempotencyKey));
    }

    private String order(String start, String paymentMethod) {
        return "{\"idOffer\":%d,\"visitDate\":\"%s\",\"paymentMethod\":\"%s\"}".formatted(offerId, start, paymentMethod);
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
