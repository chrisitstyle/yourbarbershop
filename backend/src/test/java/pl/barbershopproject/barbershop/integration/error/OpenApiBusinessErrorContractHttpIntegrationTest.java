package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.client.ResourceAccessException;
import pl.barbershopproject.barbershop.auth.exception.InvalidCaptchaException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/** Triggers business errors over HTTP and compares them with the generated OpenAPI document. */
class OpenApiBusinessErrorContractHttpIntegrationTest extends BaseIntegrationTest {

    private static final String FIRST_DAY = "2026-02-05T";
    private static final String SECOND_DAY = "2026-02-06T";
    private static final String MISSING_ID = "999999";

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
    private ErrorResponseContract contract;
    private long offerId;

    @BeforeEach
    void loadDocument() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void customerBookingErrors() throws Exception {
        created("/orders", USER, order(FIRST_DAY + "10:00:00", "GOTOWKA"), "first");

        assertCode("APPOINTMENT_SLOT_TAKEN", error(409, "POST /orders", "/orders", USER,
                order(FIRST_DAY + "10:00:00", "GOTOWKA"), "second"));
        error(409, "POST /orders", "/orders", USER, order(FIRST_DAY + "12:00:00", "GOTOWKA"), "first");
        error(404, "POST /orders", "/orders", USER,
                order(FIRST_DAY + "12:00:00", "GOTOWKA").replace(":" + offerId + ",", ":" + MISSING_ID + ","), "third");
        error(400, "POST /orders", "/orders", USER, order("2020-01-01T10:00:00", "GOTOWKA"), "fourth");
        error(400, "POST /orders", "/orders", USER, order(FIRST_DAY + "10:07:00", "GOTOWKA"), "fifth");
        error(400, "POST /orders", "/orders", USER, order("2029-02-05T10:00:00", "GOTOWKA"), "sixth");
        assertCode("ONLINE_PAYMENT_UNAVAILABLE", error(400, "POST /orders", "/orders", USER,
                order("2026-01-16T13:05:00", "KARTA_ONLINE"), "seventh"));

        assertCode("APPOINTMENT_SLOT_TAKEN", error(409, "POST /guestorders", "/guestorders", ANONYMOUS,
                guest(FIRST_DAY + "10:00:00", "GOTOWKA"), "first"));
        error(400, "POST /guestorders", "/guestorders", ANONYMOUS, guest(FIRST_DAY + "10:07:00", "GOTOWKA"), "second");
        error(404, "POST /guestorders", "/guestorders", ANONYMOUS, guest(FIRST_DAY + "12:00:00", "GOTOWKA")
                .replace("\"idOffer\":" + offerId, "\"idOffer\":" + MISSING_ID), "fourth");
        assertCode("ONLINE_PAYMENT_UNAVAILABLE", error(400, "POST /guestorders", "/guestorders", ANONYMOUS,
                guest("2026-01-16T13:05:00", "KARTA_ONLINE"), "third"));
    }

    @Test
    void orderAdministrationErrors() throws Exception {
        created("/orders", USER, order(FIRST_DAY + "10:00:00", "GOTOWKA"), "customer");
        created("/guestorders", ANONYMOUS, guest(FIRST_DAY + "16:00:00", "GOTOWKA"), "guest");
        String orderPath = "/orders/" + queryForNumber("SELECT MAX(id_order) FROM user_order");
        String guestPath = "/guestorders/" + queryForNumber("SELECT MAX(id_guest_order) FROM guest_order");
        String customerId = userId("johndoe@example.com");

        assertCode("APPOINTMENT_STALE", error(409, "PUT /orders/{idOrder}", orderPath, ADMIN,
                orderUpdate(FIRST_DAY + "10:00:00", "NOWE", 77)));
        assertCode("APPOINTMENT_SLOT_TAKEN", error(409, "PUT /orders/{idOrder}", orderPath, ADMIN,
                orderUpdate(FIRST_DAY + "16:00:00", "ZREALIZOWANE", 0)));
        error(409, "PUT /orders/{idOrder}", orderPath, ADMIN, orderUpdate(FIRST_DAY + "10:00:00", "ANULOWANE", 0));
        error(400, "PUT /orders/{idOrder}", orderPath, ADMIN, orderUpdate(FIRST_DAY + "10:00:00", "INVALID", 0));
        error(400, "PUT /orders/{idOrder}", orderPath, ADMIN, orderUpdate("2029-02-05T10:00:00", "NOWE", 0));
        error(404, "PUT /orders/{idOrder}", "/orders/" + MISSING_ID, ADMIN,
                orderUpdate(FIRST_DAY + "10:00:00", "NOWE", 0));
        error(400, "GET /orders", "/orders?orderStatus=INVALID", ADMIN, null);

        String guestUpdate = guest(FIRST_DAY + "16:00:00", "GOTOWKA").replace("}", ",\"expectedVersion\":%d}");
        error(404, "PUT /guestorders/{idGuestOrder}", "/guestorders/" + MISSING_ID, ADMIN, guestUpdate.formatted(0));
        assertCode("APPOINTMENT_STALE", error(409, "PUT /guestorders/{idGuestOrder}", guestPath, ADMIN,
                guestUpdate.formatted(9)));
        error(400, "PUT /guestorders/{idGuestOrder}", guestPath, ADMIN,
                guestUpdate.formatted(0).replace("\"email\":\"guest@example.com\"", "\"email\":null"));
        error(400, "GET /guestorders", "/guestorders?orderStatus=INVALID", ADMIN, null);

        error(409, "DELETE /users/{idUser}", "/users/" + customerId, ADMIN, null);
        jdbc.update("UPDATE payment SET payment_status = 'OPLACONA', payment_method = 'KARTA_ONLINE'");
        error(409, "DELETE /orders/{idOrder}", orderPath, ADMIN, null);
        error(409, "DELETE /guestorders/{idGuestOrder}", guestPath, ADMIN, null);
    }

    @Test
    void administratorAppointmentErrors() throws Exception {
        String operation = "POST /admin/appointments";
        created("/admin/appointments", ADMIN, appointment(SECOND_DAY + "10:00:00", offerId), "first");

        assertCode("APPOINTMENT_SLOT_TAKEN", error(409, operation, "/admin/appointments", ADMIN,
                appointment(SECOND_DAY + "10:00:00", offerId), "second"));
        error(409, operation, "/admin/appointments", ADMIN, appointment(SECOND_DAY + "12:00:00", offerId), "first");
        error(404, operation, "/admin/appointments", ADMIN,
                appointment(SECOND_DAY + "12:00:00", Long.parseLong(MISSING_ID)), "third");
        error(400, operation, "/admin/appointments", ADMIN, appointment("2020-01-01T12:00:00", offerId), "fourth");
        error(400, operation, "/admin/appointments", ADMIN, appointment(SECOND_DAY + "12:00:00", offerId),
                "x".repeat(256));
        error(400, operation, "/admin/appointments", ADMIN, appointment(SECOND_DAY + "12:00:00", offerId));
        error(400, "POST /admin/appointments/calendar/search", "/admin/appointments/calendar/search", ADMIN,
                "{\"from\":\"2026-02-01\",\"to\":\"2026-02-28\",\"paymentStatus\":\"INVALID\"}");
        error(400, "GET /admin/appointments/availability", "/admin/appointments/availability?date=2020-01-01",
                ADMIN, null);
        error(404, "GET /admin/appointments/availability",
                "/admin/appointments/availability?date=2026-02-05&offerId=" + MISSING_ID, ADMIN, null);
        error(400, "GET /admin/appointments/calendar",
                "/admin/appointments/calendar?from=2026-01-01&to=2026-05-01", ADMIN, null);
        error(404, "GET /admin/appointments/calendar/{type}/{id}", "/admin/appointments/calendar/order/" + MISSING_ID,
                ADMIN, null);
    }

    @Test
    void publicAvailabilityErrors() throws Exception {
        String daily = "GET /appointments/availability";
        String monthly = "GET /appointments/availability/monthly";

        error(400, daily, "/appointments/availability?offerId=" + offerId + "&date=2020-01-01", ANONYMOUS, null);
        error(400, daily, "/appointments/availability?offerId=-1&date=2026-02-05", ANONYMOUS, null);
        error(404, daily, "/appointments/availability?offerId=" + MISSING_ID + "&date=2026-02-05", ANONYMOUS, null);
        error(400, monthly, "/appointments/availability/monthly?offerId=" + offerId + "&month=2020-01",
                ANONYMOUS, null);
        error(400, monthly, "/appointments/availability/monthly?offerId=-1&month=2026-02", ANONYMOUS, null);
        error(404, monthly, "/appointments/availability/monthly?offerId=" + MISSING_ID + "&month=2026-02",
                ANONYMOUS, null);
    }

    @Test
    void reschedulingAndCancellationErrors() throws Exception {
        created("/orders", USER, order(FIRST_DAY + "10:00:00", "GOTOWKA"), "moved");
        created("/orders", USER, order(SECOND_DAY + "10:00:00", "GOTOWKA"), "blocking");
        long orderId = queryForNumber("SELECT MIN(id_order) FROM user_order");
        String move = "POST /admin/appointments/{type}/{id}/reschedule";
        String movePath = "/admin/appointments/order/" + orderId + "/reschedule";
        String availability = "GET /admin/appointments/{type}/{id}/reschedule/availability";
        String cancel = "POST /admin/orders/{orderId}/cancel";
        String cancelPath = "/admin/orders/" + orderId + "/cancel?expectedVersion=";

        assertCode("APPOINTMENT_STALE", error(409, move, movePath, ADMIN, newStart(SECOND_DAY + "14:00:00", 55), "a"));
        assertCode("APPOINTMENT_SLOT_TAKEN",
                error(409, move, movePath, ADMIN, newStart(SECOND_DAY + "10:00:00", 0), "b"));
        error(400, move, movePath, ADMIN, newStart(FIRST_DAY + "10:00:00", 0), "c");
        error(400, move, movePath, ADMIN, "{}", "d");
        error(400, move, movePath, ADMIN, newStart(SECOND_DAY + "14:00:00", 0), "x".repeat(256));
        error(404, move, movePath.replace("/" + orderId + "/", "/" + MISSING_ID + "/"), ADMIN,
                newStart(SECOND_DAY + "14:00:00", 0), "e");
        error(404, availability, movePath.replace("/" + orderId + "/", "/" + MISSING_ID + "/")
                + "/availability?date=2026-02-05", ADMIN, null);

        assertCode("APPOINTMENT_STALE", error(409, cancel, cancelPath + 44, ADMIN, null));
        error(404, cancel, "/admin/orders/" + MISSING_ID + "/cancel?expectedVersion=0", ADMIN, null);
        error(404, "POST /admin/guest-orders/{guestOrderId}/cancel",
                "/admin/guest-orders/" + MISSING_ID + "/cancel?expectedVersion=0", ADMIN, null);
        jdbc.update("UPDATE user_order SET order_status = 'ZREALIZOWANE' WHERE id_order = ?", orderId);
        error(409, cancel, cancelPath + 0, ADMIN, null);
        assertCode("APPOINTMENT_NOT_FUTURE_OR_PLANNED",
                error(409, move, movePath, ADMIN, newStart(SECOND_DAY + "14:00:00", 0), "f"));
        error(409, availability, movePath + "/availability?date=2026-02-05", ADMIN, null);
    }

    @Test
    void guestCancellationConflicts() throws Exception {
        created("/guestorders", ANONYMOUS, guest(FIRST_DAY + "10:00:00", "GOTOWKA"), "guest");
        String operation = "POST /admin/guest-orders/{guestOrderId}/cancel";
        String path = "/admin/guest-orders/" + queryForNumber("SELECT MAX(id_guest_order) FROM guest_order")
                + "/cancel?expectedVersion=";

        assertCode("APPOINTMENT_STALE", error(409, operation, path + 44, ADMIN, null));
        jdbc.update("UPDATE guest_order SET order_status = 'ZREALIZOWANE'");
        error(409, operation, path + 0, ADMIN, null);
    }

    @Test
    void accountErrors() throws Exception {
        String registration = """
                {"firstname":"Jan","lastname":"Nowak","email":"johndoe@example.com",
                 "password":"Secret password 123","captchaToken":"token"}
                """;
        String forgotten = "{\"email\":\"johndoe@example.com\",\"captchaToken\":\"token\"}";
        error(401, "POST /login", "/login", ANONYMOUS,
                "{\"email\":\"johndoe@example.com\",\"password\":\"incorrect\"}");
        error(401, "POST /login/email-code/verify", "/login/email-code/verify", ANONYMOUS,
                "{\"email\":\"johndoe@example.com\",\"code\":\"123456\"}");
        error(401, "POST /auth/refresh", "/auth/refresh", ANONYMOUS, null);
        error(422, "POST /register", "/register", ANONYMOUS, registration);
        error(400, "POST /reset-password", "/reset-password", ANONYMOUS,
                "{\"token\":\"unknown\",\"newPassword\":\"Secret password 123\","
                        + "\"confirmPassword\":\"Secret password 123\"}");

        doThrow(new InvalidCaptchaException("Invalid CAPTCHA")).when(captchaService).verify(any());
        error(400, "POST /register", "/register", ANONYMOUS, registration);
        error(400, "POST /forgot-password", "/forgot-password", ANONYMOUS, forgotten);
        doThrow(new ResourceAccessException("unavailable")).when(captchaService).verify(any());
        error(500, "POST /register", "/register", ANONYMOUS, registration);
        error(500, "POST /forgot-password", "/forgot-password", ANONYMOUS, forgotten);
    }

    @Test
    void userAdministrationErrors() throws Exception {
        String user = "{\"firstname\":\"%s\",\"lastname\":\"Nowak\",\"email\":\"%s\","
                + "\"password\":\"Secret password 123\",\"role\":\"%s\"}";
        String update = "{\"firstname\":\"Jan\",\"lastname\":\"Nowak\",\"email\":\"admin@test.com\"}";
        String administratorPath = "/users/" + userId("admin@test.com");

        error(422, "POST /users", "/users", ADMIN, user.formatted("Jan", "johndoe@example.com", "USER"));
        error(400, "POST /users", "/users", ADMIN, user.formatted("Jan", "new@example.com", "INVALID"));
        error(422, "PUT /users/{idUser}", "/users/" + userId("johndoe@example.com"), ADMIN, update);
        error(404, "PUT /users/{idUser}", "/users/" + MISSING_ID, ADMIN, update);
        error(400, "PUT /users/{idUser}", "/users/invalid", ADMIN, update);
        // The value passes validation but exceeds the database column.
        String longName = "x".repeat(300);
        error(500, "POST /users", "/users", ADMIN, user.formatted(longName, "new@example.com", "USER"));
        error(500, "PUT /users/{idUser}", "/users/" + userId("johndoe@example.com"), ADMIN,
                "{\"firstname\":\"%s\",\"lastname\":\"Nowak\",\"email\":\"johndoe@example.com\"}".formatted(longName));
        error(403, "GET /users/{idUser}", administratorPath, USER, null);
        error(403, "DELETE /users/{idUser}", administratorPath, ADMIN, null);
        error(403, "DELETE /users/{idUser}", administratorPath, USER, null);
    }

    @Test
    void offerAndIncidentFilterErrors() throws Exception {
        String offer = "{\"kind\":\"Haircut\",\"cost\":100.00}";
        String latePayments = "/admin/payment-incidents/late-payments";

        error(404, "PUT /offers/{idOffer}", "/offers/" + MISSING_ID, ADMIN, offer);
        error(400, "PUT /offers/{idOffer}", "/offers/invalid", ADMIN, offer);
        error(400, "GET /admin/checkout-incidents", "/admin/checkout-incidents?page=-1", ADMIN, null);
        error(400, "GET " + latePayments, latePayments + "?reservationType=USER", ADMIN, null);
    }

    @Test
    void emailTransportErrors() throws Exception {
        error(400, "POST /send-email", "/send-email", ADMIN,
                "{\"to\":\"client@github.placeholder.com\",\"subject\":\"Subject\",\"message\":\"Message\"}");
        doThrow(new MailSendException("unavailable")).when(mailSender).send(any(SimpleMailMessage.class));

        error(502, "POST /send-email", "/send-email", ADMIN,
                "{\"to\":\"client@example.com\",\"subject\":\"Subject\",\"message\":\"Message\"}");
    }

    @ParameterizedTest
    @CsvSource({"/login, 5", "/register, 3", "/login/email-code/request, 3", "/login/email-code/verify, 5",
            "/forgot-password, 3", "/reset-password, 5"})
    void requestsAboveTheLimitAreRejected(String path, int limit) throws Exception {
        Map<String, String> sameAddress = Map.of("X-Forwarded-For", "203.0.113.21");
        for (int attempt = 0; attempt < limit; attempt++) {
            contract.assertError(400, "POST " + path, path, ANONYMOUS, "{}", sameAddress);
        }

        contract.assertError(429, "POST " + path, path, ANONYMOUS, "{}", sameAddress);
    }

    /** Token refresh is checked only if the refresh cookie is present. */
    @ParameterizedTest
    @ValueSource(strings = {"/login", "/register", "/login/email-code/verify", "/auth/refresh", "/auth/logout"})
    void missingBrowserSourceIsForbidden(String path) throws Exception {
        HttpResponse<String> response = contract.assertError(403, "POST " + path, path, ANONYMOUS, "{}",
                Map.of(HttpHeaders.ORIGIN, "", HttpHeaders.COOKIE, "refresh_token=unknown"));

        assertThat(response.body()).isEmpty();
    }

    @Test
    void untrustedOriginIsRejectedWithAText() throws Exception {
        HttpResponse<String> untrusted = client.send("POST", "/login", ANONYMOUS, "{}",
                Map.of(HttpHeaders.ORIGIN, "https://untrusted.example"));
        assertThat(untrusted.statusCode()).isEqualTo(403);
        assertThat(untrusted.body()).isEqualTo("Invalid CORS request");
        assertThat(untrusted.headers().firstValue(HttpHeaders.CONTENT_TYPE)).isEmpty();
        assertThat(contract.document().at("/paths/~1login/post/responses/403/description").asString())
                .contains("Invalid CORS request", "empty");
    }

    private HttpResponse<String> error(int status, String operation, String path, ClientCredential credential,
                                       String body) throws IOException, InterruptedException {
        return contract.assertError(status, operation, path, credential, body, Map.of());
    }

    private HttpResponse<String> error(int status, String operation, String path, ClientCredential credential,
                                       String body, String idempotencyKey) throws IOException, InterruptedException {
        return contract.assertError(status, operation, path, credential, body,
                Map.of("Idempotency-Key", idempotencyKey));
    }

    private void created(String path, ClientCredential credential, String body, String idempotencyKey)
            throws IOException, InterruptedException {
        HttpResponse<String> response = client.send("POST", path, credential, body,
                Map.of("Idempotency-Key", idempotencyKey));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    }

    private void assertCode(String code, HttpResponse<String> response) {
        assertThat(objectMapper.readTree(response.body()).path("code").asString("")).isEqualTo(code);
        assertThat(contract.document().at("/components/schemas/ErrorDTO/properties/code/description").asString())
                .contains(code);
    }

    private String order(String start, String paymentMethod) {
        return "{\"idOffer\":%d,\"visitDate\":\"%s\",\"paymentMethod\":\"%s\"}"
                .formatted(offerId, start, paymentMethod);
    }

    private String guest(String start, String paymentMethod) {
        return """
                {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"guest@example.com",\
                "idOffer":%d,"visitDate":"%s","paymentMethod":"%s"}""".formatted(offerId, start, paymentMethod);
    }

    private String orderUpdate(String start, String status, long version) {
        return "{\"idOffer\":%d,\"visitDate\":\"%s\",\"orderStatus\":\"%s\",\"expectedVersion\":%d}"
                .formatted(offerId, start, status, version);
    }

    private static String appointment(String start, long selectedOfferId) {
        return """
                {"offerId":%d,"start":"%s","sendConfirmation":false,"customer":{"type":"GUEST","firstName":"Anna",
                 "lastName":"Nowak","phone":"500600700","email":"guest@example.com"}}
                """.formatted(selectedOfferId, start);
    }

    private static String newStart(String start, long version) {
        return "{\"newStart\":\"%s\",\"expectedVersion\":%d,\"sendNotification\":false}".formatted(start, version);
    }

    private String userId(String email) {
        return Long.toString(queryForNumber("SELECT id_user FROM user WHERE email = ?", email));
    }

    private long queryForNumber(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
