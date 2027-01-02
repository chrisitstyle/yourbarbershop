package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/**
 * Requires rejected appointment and calendar requests to keep their messages and to leave existing bookings unchanged.
 * The clock shows 2026-01-16 13:00 in Europe/Warsaw.
 */
class AppointmentRejectionHttpIntegrationTest extends BaseIntegrationTest {

    private static final String UNAVAILABLE_START_MESSAGE =
            "Wybierz przyszły termin zgodny z siatką godzin pracy salonu";
    private static final String HORIZON_MESSAGE = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";
    private static final String MISSING_APPOINTMENT_MESSAGE = "Appointment not found";
    private static final String KEY_CONFLICT_MESSAGE =
            "Idempotency-Key został już użyty dla innych danych żądania";
    private static final String MOVE = "POST /admin/appointments/{type}/{id}/reschedule";
    private static final String ORDER_START = "2026-02-05T10:00";
    private static final String GUEST_ORDER_START = "2026-02-06T10:00";
    private static final String AVAILABLE_START = "2026-02-05T12:00";
    private static final List<String> ELAPSED_STARTS = List.of("2025-02-05T10:00", "2026-01-16T13:00");
    private static final Map<String, String> MESSAGES_BY_UPCOMING_START = Map.of(
            "2026-02-05T12:07", UNAVAILABLE_START_MESSAGE,
            "2026-02-05T03:00", UNAVAILABLE_START_MESSAGE,
            "2028-01-03T10:00", HORIZON_MESSAGE);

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

    @MockitoBean
    private EmailSenderService emailSender;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    private final DomainEventRecorder eventRecorder = new DomainEventRecorder();
    private AuditLogAwaiter auditLogAwaiter;
    private HttpApiClient client;
    private ErrorResponseContract contract;
    private long offerId;

    @BeforeEach
    void setUp() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        applicationContext.addApplicationListener(eventRecorder);
        auditLogAwaiter = new AuditLogAwaiter(jdbc, eventRecorder);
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

    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '|', textBlock = """
            /appointments/availability         | offerId=OFFER&date=2026-01-15                   | Data wizyty nie może być przeszła
            /appointments/availability         | offerId=OFFER&date=2028-01-01                   | Rezerwacja jest możliwa maksymalnie do 31.12.2027.
            /appointments/availability/monthly | offerId=OFFER&month=2025-12                     | Invalid availability month
            /appointments/availability/monthly | offerId=OFFER&month=2026-02&includeNext=true    | Nearest availability requires the current salon month
            /appointments/availability/monthly | offerId=OFFER&month=2028-01                     | Rezerwacja jest możliwa maksymalnie do 31.12.2027.
            /admin/appointments/availability   | offerId=OFFER&date=2026-01-15                   | Invalid appointment availability date or offer
            /admin/appointments/availability   | date=2026-02-05&includeNext=true                | Invalid appointment availability date or offer
            /admin/appointments/availability   | offerId=OFFER&date=2028-01-01                   | Rezerwacja jest możliwa maksymalnie do 31.12.2027.
            /admin/appointments/calendar       | from=2026-02-05&to=2026-02-05                   | Invalid range
            /admin/appointments/calendar       | from=1000-01-01&to=1000-01-02                   | Invalid range
            /admin/appointments/calendar       | from=2026-01-01&to=2026-02-13                   | Expected a supported calendar range of 1 to 42 days
            """)
    void unsupportedDateParameterIsRejected(String path, String query, String message) throws Exception {
        HttpResponse<String> response = contract.assertError(400, "GET " + path,
                path + "?" + query.replace("OFFER", Long.toString(offerId)), ADMIN, null, Map.of());

        assertError(HttpStatus.BAD_REQUEST, message, response);
    }

    @ParameterizedTest
    @CsvSource({"paymentStatus, UNKNOWN", "paymentMethod, UNKNOWN", "appointmentStatus, ANULOWANE"})
    void unsupportedCalendarFilterIsRejected(String filter, String value) throws Exception {
        String path = "/admin/appointments/calendar/search";
        HttpResponse<String> response = contract.assertError(400, "POST " + path, path, ADMIN, """
                {"from":"2026-02-01","to":"2026-02-28","%s":"%s"}""".formatted(filter, value), Map.of());

        assertError(HttpStatus.BAD_REQUEST, "Invalid calendar filters", response);
    }

    @ParameterizedTest
    @CsvSource({
            "order/0, BAD_REQUEST, Invalid appointment identifier",
            "guest-order/-1, BAD_REQUEST, Invalid appointment identifier",
            "unknown/1, BAD_REQUEST, Invalid appointment type",
            "order/999999, NOT_FOUND, Appointment not found",
            "guest-order/999999, NOT_FOUND, Appointment not found"
    })
    void unavailableDetailsAreReported(String appointment, HttpStatus status, String message) throws Exception {
        HttpResponse<String> response = contract.assertError(status.value(),
                "GET /admin/appointments/calendar/{type}/{id}", "/admin/appointments/calendar/" + appointment,
                ADMIN, null, Map.of());

        assertError(status, message, response);
    }

    /** Request validation counts the surrounding whitespace, which the search removes before its own check. */
    @ParameterizedTest(name = "query = {0}")
    @ValueSource(strings = {" a", "a ", " a ", "\\ta"})
    void customerSearchShorterThanTwoCharactersWithoutWhitespaceIsRejected(String query) throws Exception {
        HttpResponse<String> response = searchCustomers("{\"query\":\"" + query + "\"}");

        assertError(HttpStatus.BAD_REQUEST, "Invalid customer search", response);
        JsonNode example = contract.document().at("/paths/~1admin~1appointments~1customers~1search/post/responses/400"
                + "/content/application~1json/examples/Too short without surrounding whitespace/value");
        assertThat(example.path("message").asString(null)).isEqualTo("Invalid customer search");
    }

    @ParameterizedTest(name = "body = {0}")
    @ValueSource(strings = {"{\"query\":\"\"}", "{\"query\":\"   \"}", "{\"query\":\"a\"}", "{\"query\":null}", "{}", "{"})
    void customerSearchRejectedByRequestValidationReturnsProblemDetails(String body) throws Exception {
        HttpResponse<String> response = searchCustomers(body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE))
                .contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(objectMapper.readTree(response.body()).path("detail").asString(null))
                .isEqualTo("Invalid administrator appointment request");
    }

    @ParameterizedTest(name = "query = {0}")
    @ValueSource(strings = {"Jo", "John", " John ", "johndoe@example.com"})
    void customerSearchIgnoresSurroundingWhitespace(String query) throws Exception {
        HttpResponse<String> response = searchCustomers("{\"query\":\"" + query + "\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(objectMapper.readTree(response.body()).values())
                .extracting(customer -> customer.path("displayName").asString("")).contains("John Doe");
    }

    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void movePreviewIsRejected(String type) throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        String operation = "GET /admin/appointments/{type}/{id}/reschedule/availability";
        String path = "/admin/appointments/" + type + "/%d/reschedule/availability?%s";

        assertError(HttpStatus.BAD_REQUEST, "Invalid range", contract.assertError(400, operation,
                path.formatted(id, "date=2026-02-05&from=2026-02-05"), ADMIN, null, Map.of()));
        assertError(HttpStatus.BAD_REQUEST, "Invalid range", contract.assertError(400, operation,
                path.formatted(id, "from=2026-02-05"), ADMIN, null, Map.of()));
        assertError(HttpStatus.BAD_REQUEST, HORIZON_MESSAGE, contract.assertError(400, operation,
                path.formatted(id, "date=2028-01-01"), ADMIN, null, Map.of()));
        assertError(HttpStatus.NOT_FOUND, MISSING_APPOINTMENT_MESSAGE, contract.assertError(404, operation,
                path.formatted(id + 1000, "date=2026-02-05"), ADMIN, null, Map.of()));
    }

    /** Request validation rejects elapsed starts of customer bookings earlier, in another format. */
    @Test
    void rejectedCustomerBookingSavesNothing() throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        for (Map.Entry<String, String> rejection : MESSAGES_BY_UPCOMING_START.entrySet()) {
            String start = rejection.getKey();
            assertError(HttpStatus.BAD_REQUEST, rejection.getValue(), contract.assertError(400, "POST /orders",
                    "/orders", USER, order(start), key("order" + start)));
            assertError(HttpStatus.BAD_REQUEST, rejection.getValue(), contract.assertError(400, "POST /guestorders",
                    "/guestorders", ANONYMOUS, guestOrder(start), key("guest" + start)));
        }

        assertThat(bookingState()).isEqualTo(initialState);
        assertThat(queryForNumber("SELECT COUNT(*) FROM idempotency_request")).isZero();
        verifyNoInteractions(emailSender);
    }

    @Test
    void rejectedEditKeepsTheBooking() throws Exception {
        long orderId = bookedOrder();
        long guestOrderId = bookedGuestOrder();
        List<Map<String, Object>> initialState = bookingState();

        for (Map.Entry<String, String> rejection : messagesByRejectedStart().entrySet()) {
            String start = rejection.getKey();
            String orderUpdate = """
                    {"idOffer":%d,"visitDate":"%s","orderStatus":"NOWE","expectedVersion":0}"""
                    .formatted(offerId, start);
            String guestOrderUpdate = guestOrder(start).replace("}", ",\"expectedVersion\":0}");
            assertError(HttpStatus.BAD_REQUEST, rejection.getValue(), contract.assertError(400,
                    "PUT /orders/{idOrder}", "/orders/" + orderId, ADMIN, orderUpdate, Map.of()));
            assertError(HttpStatus.BAD_REQUEST, rejection.getValue(), contract.assertError(400,
                    "PUT /guestorders/{idGuestOrder}", "/guestorders/" + guestOrderId, ADMIN, guestOrderUpdate,
                    Map.of()));
        }

        assertThat(bookingState()).isEqualTo(initialState);
        verifyNoInteractions(emailSender);
    }

    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void rejectedMoveKeepsTheBookingAndRepeatsTheSameError(String type) throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        List<Map<String, Object>> initialState = bookingState();

        for (int attempt = 0; attempt < 2; attempt++) {
            assertError(HttpStatus.BAD_REQUEST, "Unchanged appointment time",
                    move(400, type, id, type.equals("order") ? ORDER_START : GUEST_ORDER_START));
            for (Map.Entry<String, String> rejection : messagesByRejectedStart().entrySet()) {
                assertError(HttpStatus.BAD_REQUEST, rejection.getValue(), move(400, type, id, rejection.getKey()));
            }
        }

        assertRejectedWithoutSideEffects(initialState, 1 + messagesByRejectedStart().size());
    }

    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void moveOfAMissingAppointmentIsNotFoundOnEveryAttempt(String type) throws Exception {
        long missingId = (type.equals("order") ? bookedOrder() : bookedGuestOrder()) + 1000;
        List<Map<String, Object>> initialState = bookingState();

        assertError(HttpStatus.NOT_FOUND, MISSING_APPOINTMENT_MESSAGE,
                move(404, type, missingId, AVAILABLE_START));
        assertError(HttpStatus.NOT_FOUND, MISSING_APPOINTMENT_MESSAGE,
                move(404, type, missingId, AVAILABLE_START));

        assertRejectedWithoutSideEffects(initialState, 1);
    }

    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void appointmentWithoutAPaymentCannotBePreviewedOrMoved(String type) throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        deletePayment();
        List<Map<String, Object>> initialState = bookingState();

        assertConflict("PAYMENT_NOT_ELIGIBLE", preview(409, type, id));
        assertConflict("PAYMENT_NOT_ELIGIBLE", move(409, type, id, AVAILABLE_START));
        assertConflict("PAYMENT_NOT_ELIGIBLE", move(409, type, id, AVAILABLE_START));

        assertRejectedWithoutSideEffects(initialState, 1);
    }

    /** A missing payment is checked as the last eligibility rule, like any other ineligible payment. */
    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void missingPaymentDoesNotOverrideEarlierChecks(String type) throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        deletePayment();
        List<Map<String, Object>> initialState = bookingState();

        assertConflict("APPOINTMENT_STALE", contract.assertError(409, MOVE, movePath(type, id), ADMIN,
                newStart(AVAILABLE_START, 7), key("move-stale")));
        assertError(HttpStatus.BAD_REQUEST, "Unchanged appointment time",
                move(400, type, id, type.equals("order") ? ORDER_START : GUEST_ORDER_START));
        assertError(HttpStatus.BAD_REQUEST, HORIZON_MESSAGE, move(400, type, id, "2028-01-03T10:00"));
        assertRejectedWithoutSideEffects(initialState, 3);

        jdbc.update("UPDATE user_order SET order_status = 'ZREALIZOWANE'");
        jdbc.update("UPDATE guest_order SET order_status = 'ZREALIZOWANE'");
        assertConflict("APPOINTMENT_NOT_FUTURE_OR_PLANNED", preview(409, type, id));
        assertConflict("APPOINTMENT_NOT_FUTURE_OR_PLANNED", move(409, type, id, AVAILABLE_START));
    }

    @ParameterizedTest(name = "{0}: {1}, {2}")
    @CsvSource({
            "order, KARTA_ONLINE, OCZEKUJE_NA_PLATNOSC", "order, KARTA_ONLINE, ZWROCONA",
            "order, BLIK_ONLINE, WYGASLA", "order, GOTOWKA, OPLACONA",
            "guest-order, KARTA_ONLINE, OCZEKUJE_NA_PLATNOSC", "guest-order, GOTOWKA, OPLACONA"
    })
    void ineligiblePaymentBlocksThePreviewAndTheMove(String type, String paymentMethod, String paymentStatus)
            throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        jdbc.update("UPDATE payment SET payment_method = ?, payment_status = ?", paymentMethod, paymentStatus);
        List<Map<String, Object>> initialState = bookingState();

        assertConflict("PAYMENT_NOT_ELIGIBLE", preview(409, type, id));
        assertConflict("PAYMENT_NOT_ELIGIBLE", move(409, type, id, AVAILABLE_START));

        assertRejectedWithoutSideEffects(initialState, 1);
    }

    /** The key stays bound to the submitted data, but a rejection is not stored as the result. */
    @ParameterizedTest
    @CsvSource({"order", "guest-order"})
    void moveRejectedWithoutAPaymentCanBeRetriedAndReplayedWithTheSameKey(String type) throws Exception {
        long id = type.equals("order") ? bookedOrder() : bookedGuestOrder();
        Map<String, Object> payment = deletePayment();
        assertConflict("PAYMENT_NOT_ELIGIBLE", move(409, type, id, AVAILABLE_START));
        assertError(HttpStatus.CONFLICT, KEY_CONFLICT_MESSAGE, contract.assertError(409, MOVE, movePath(type, id),
                ADMIN, newStart("2026-02-05T14:00", 0), key("move" + AVAILABLE_START)));

        new SimpleJdbcInsert(jdbc).withTableName("payment").execute(payment);
        HttpResponse<String> completedMove = sendMove(type, id, AVAILABLE_START);
        assertThat(completedMove.statusCode()).as(completedMove.body()).isEqualTo(200);
        verify(emailSender, timeout(3000)).sendHtmlEmail(anyString(), anyString(), anyString(), anyString());
        auditLogAwaiter.awaitCommittedEntries();
        assertThat(queryForNumber("SELECT COUNT(*) FROM audit_logs")).isEqualTo(2);
        clearInvocations(emailSender);
        eventRecorder.clear();

        deletePayment();
        List<Map<String, Object>> stateBeforeReplay = bookingState();
        HttpResponse<String> replay = sendMove(type, id, AVAILABLE_START);

        assertThat(replay.statusCode()).as(replay.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(completedMove.body());
        assertThat(bookingState()).isEqualTo(stateBeforeReplay);
        assertThat(eventRecorder.publishedEvents()).isEmpty();
        verifyNoInteractions(emailSender);
    }

    @Test
    void administratorBookingForAMissingCustomerIsNotFound() throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        HttpResponse<String> response = contract.assertError(404, "POST /admin/appointments", "/admin/appointments",
                ADMIN, """
                        {"offerId":%d,"start":"%s","sendConfirmation":true,
                         "customer":{"type":"REGISTERED","userId":999999}}
                        """.formatted(offerId, ORDER_START), key("missing-customer"));

        assertError(HttpStatus.NOT_FOUND, "Customer not found", response);
        assertThat(bookingState()).isEqualTo(initialState);
        verifyNoInteractions(emailSender);
    }

    /** Administrator edits and moves reject every start in the appointment rules, after request validation. */
    private static Map<String, String> messagesByRejectedStart() {
        Map<String, String> messages = new HashMap<>(MESSAGES_BY_UPCOMING_START);
        ELAPSED_STARTS.forEach(start -> messages.put(start, UNAVAILABLE_START_MESSAGE));
        return messages;
    }

    private HttpResponse<String> move(int expectedStatus, String type, long id, String start)
            throws IOException, InterruptedException {
        return contract.assertError(expectedStatus, MOVE, movePath(type, id), ADMIN, newStart(start, 0),
                key("move" + start));
    }

    private HttpResponse<String> sendMove(String type, long id, String start)
            throws IOException, InterruptedException {
        return client.send("POST", movePath(type, id), ADMIN, newStart(start, 0), key("move" + start));
    }

    private HttpResponse<String> preview(int expectedStatus, String type, long id)
            throws IOException, InterruptedException {
        return contract.assertError(expectedStatus,
                "GET /admin/appointments/{type}/{id}/reschedule/availability",
                movePath(type, id) + "/availability?date=2026-02-05", ADMIN, null, Map.of());
    }

    private HttpResponse<String> searchCustomers(String body) throws IOException, InterruptedException {
        String path = "/admin/appointments/customers/search";
        HttpResponse<String> response = client.send("POST", path, ADMIN, body, Map.of());
        assertThat(contract.differences("POST " + path, response)).isEmpty();
        return response;
    }

    private static String movePath(String type, long id) {
        return "/admin/appointments/%s/%d/reschedule".formatted(type, id);
    }

    private static String newStart(String start, long expectedVersion) {
        return """
                {"newStart":"%s","expectedVersion":%d,"sendNotification":true}""".formatted(start, expectedVersion);
    }

    /** @return deleted row of the only booking */
    private Map<String, Object> deletePayment() {
        Map<String, Object> payment = jdbc.queryForMap("SELECT * FROM payment");
        jdbc.update("UPDATE idempotency_request SET payment_id = NULL");
        jdbc.update("DELETE FROM payment");
        return payment;
    }

    private long bookedOrder() throws IOException, InterruptedException {
        book("/orders", USER, order(ORDER_START));
        return queryForNumber("SELECT MAX(id_order) FROM user_order");
    }

    private long bookedGuestOrder() throws IOException, InterruptedException {
        book("/guestorders", ANONYMOUS, guestOrder(GUEST_ORDER_START));
        return queryForNumber("SELECT MAX(id_guest_order) FROM guest_order");
    }

    /** Waits for the audit entry and the confirmation, which are created asynchronously after the commit. */
    private void book(String path, ClientCredential credential, String body) throws IOException, InterruptedException {
        long auditedBookings = queryForNumber("SELECT COUNT(*) FROM audit_logs");
        HttpResponse<String> booking = client.send("POST", path, credential, body, key("booking"));
        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
        auditLogAwaiter.awaitCommittedEntries();
        assertThat(queryForNumber("SELECT COUNT(*) FROM audit_logs")).isEqualTo(auditedBookings + 1);
        verify(emailSender, timeout(3000)).sendHtmlEmail(anyString(), anyString(), anyString(), anyString());
        clearInvocations(emailSender);
        eventRecorder.clear();
    }

    private String order(String start) {
        return """
                {"idOffer":%d,"visitDate":"%s","paymentMethod":"GOTOWKA"}""".formatted(offerId, start);
    }

    private String guestOrder(String start) {
        return """
                {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"anna@example.com",\
                "idOffer":%d,"visitDate":"%s","paymentMethod":"GOTOWKA"}""".formatted(offerId, start);
    }

    private static Map<String, String> key(String value) {
        return Map.of("Idempotency-Key", value);
    }

    private void assertError(HttpStatus status, String message, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status.value());
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
        assertThat(error.path("message").asString(null)).isEqualTo(message);
        assertThat(error.path("status").asString(null)).isEqualTo(status.name());
    }

    /** The message of these errors repeats the code. */
    private void assertConflict(String code, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp", "code");
        assertThat(error.path("code").asString(null)).isEqualTo(code);
        assertThat(error.path("message").asString(null)).isEqualTo(code);
        assertThat(error.path("status").asString(null)).isEqualTo("CONFLICT");
    }

    /** Rejected moves keep their keys, but store no result for a replay. */
    private void assertRejectedWithoutSideEffects(List<Map<String, Object>> initialState, int registeredMoves) {
        assertThat(bookingState()).isEqualTo(initialState);
        assertThat(eventRecorder.publishedEvents()).isEmpty();
        verifyNoInteractions(emailSender);
        assertThat(jdbc.queryForList("""
                SELECT status, rescheduling_result, completed_at FROM idempotency_request
                WHERE idempotency_key LIKE 'move%'
                """)).hasSize(registeredMoves).allSatisfy(request -> assertThat(request)
                .containsEntry("status", "PROCESSING")
                .containsEntry("rescheduling_result", null)
                .containsEntry("completed_at", null));
    }

    /** Row checksums of every table a booking changes, except for the idempotency keys checked separately. */
    private List<Map<String, Object>> bookingState() {
        auditLogAwaiter.awaitCommittedEntries();
        return jdbc.queryForList(
                "CHECKSUM TABLE user_order, guest_order, payment, payment_refund, appointment_slot, audit_logs");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
