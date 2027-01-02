package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;

/**
 * Requires JSON dates to match the documented format and rejected ones to change nothing.
 * The fixed test clock points to 2026-01-16 13:00 in Europe/Warsaw, so the dates below never expire.
 */
class DateInputHttpIntegrationTest extends BaseIntegrationTest {

    private static final String VALID_START = "2026-02-05T10:00:00";

    private static final List<String> UNREADABLE_DATE_TIMES = List.of(
            // Offsets and zones
            "\"2026-02-05T10:00:00Z\"", "\"2026-02-05T10:00Z\"", "\"2026-02-05T10:00:00.000Z\"",
            "\"2026-02-05T10:00:00z\"", "\"2026-02-05T10:00:00+00:00\"", "\"2026-02-05T10:00:00+01:00\"",
            "\"2026-02-05T10:00:00-05:00\"", "\"2026-02-05T10:00:00+01:00[Europe/Warsaw]\"",
            // Other JSON types
            "[2026,2,5,10,0]", "[2026,2,5,10,0,0]", "[2026,2,5,10,0,0,0]", "[\"2026-02-05T10:00:00\"]", "[]",
            "1770282000", "1770282000.5", "true", "{}",
            // Undocumented text
            "\" 2026-02-05T10:00:00\"", "\"2026-02-05T10:00:00 \"", "\"2026-02-05t10:00:00\"",
            "\"2026-02-05 10:00:00\"", "\"2026-02-05\"", "\"2026-2-5T10:00:00\"", "\"2026-02-05T10\"",
            "\"2026-02-05T10:00:00.\"", "\"2026-02-05T10:00:00,000\"", "\"+2026-02-05T10:00:00\"",
            "\"05.02.2026 10:00\"", "\"1770282000\"", "\"tomorrow\"",
            // Dates and times that do not exist
            "\"2026-02-29T10:00:00\"", "\"2026-02-30T10:00:00\"", "\"2026-13-01T10:00:00\"",
            "\"2026-00-05T10:00:00\"", "\"2026-02-05T24:00:00\"", "\"2026-02-05T10:60:00\"", "\"2026-02-05T10:00:60\"",
            // Years in an invalid form
            "\"0000-02-30T10:00\"", "\"-0000-01-01T10:00\"", "\"+0000-01-01T10:00\"", "\"10000-01-01T10:00\"",
            "\"+1000000000-01-01T10:00\"", "\"-1000000000-01-01T10:00\"");

    private static final List<String> UNREADABLE_DATES = List.of(
            "\"2026-02-05T00:00:00\"", "\"2026-02-05T23:30:00Z\"", "\"2026-02-05Z\"", "\"2026-02-05+01:00\"",
            "[2026,2,5]", "[\"2026-02-05\"]", "[]", "20489", "20489.5", "true", "{}",
            "\" 2026-02-05\"", "\"2026-02-05 \"", "\"20260205\"", "\"2026-2-5\"", "\"05.02.2026\"", "\"2/5/26\"",
            "\"20489\"", "\"+2026-02-05\"", "\"2026-02-29\"", "\"2026-02-30\"", "\"2026-13-01\"",
            "\"0000-02-30\"", "\"-0000-01-01\"", "\"+0000-01-01\"", "\"10000-01-01\"", "\"+1000000000-01-01\"");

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
    private ConfigurableApplicationContext applicationContext;

    private final DomainEventRecorder eventRecorder = new DomainEventRecorder();
    private AuditLogAwaiter auditLogAwaiter;
    private HttpApiClient client;
    private long offerId;
    private long orderId;
    private long guestOrderId;

    @BeforeEach
    void bookExistingAppointments() throws Exception {
        applicationContext.addApplicationListener(eventRecorder);
        auditLogAwaiter = new AuditLogAwaiter(jdbc, eventRecorder);
        client = new HttpApiClient(port, jwtService, userDetailsService);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        assertThat(send(DateInputField.ORDER_CREATION, "\"2026-02-04T12:00:00\"").statusCode()).isEqualTo(201);
        assertThat(send(DateInputField.GUEST_ORDER_CREATION, "\"2026-02-04T14:00:00\"").statusCode()).isEqualTo(201);
        orderId = queryForNumber("SELECT MAX(id_order) FROM user_order");
        guestOrderId = queryForNumber("SELECT MAX(id_guest_order) FROM guest_order");
        assertThat(auditLogAwaiter.awaitCommittedEntries()).extracting(AuditEvent::action, AuditEvent::entityId)
                .containsExactly(tuple(ActionType.ORDER_CREATED, Long.toString(orderId)),
                        tuple(ActionType.GUEST_ORDER_CREATED, Long.toString(guestOrderId)));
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

    @ParameterizedTest
    @EnumSource
    void unreadableDateIsRejectedWithoutSideEffects(DateInputField field) throws Exception {
        ErrorResponseContract contract = new ErrorResponseContract(client, objectMapper);
        List<Map<String, Object>> initialState = databaseState();
        List<String> differences = new ArrayList<>();

        for (String date : field.readsDateOnly() ? UNREADABLE_DATES : UNREADABLE_DATE_TIMES) {
            HttpResponse<String> response = send(field, date);
            if (response.statusCode() != 400
                    || !withoutTimestamp(response).equals(objectMapper.readTree(field.unreadableValueError()))) {
                differences.add("%s: %d %s".formatted(date, response.statusCode(), response.body()));
            } else {
                differences.addAll(contract.differences(field.operation(), response));
            }
        }

        assertThat(differences).isEmpty();
        assertThat(databaseState()).isEqualTo(initialState);
    }

    @ParameterizedTest
    @EnumSource
    void emptyDateKeepsTheErrorOfARequiredField(DateInputField field) throws Exception {
        List<Map<String, Object>> initialState = databaseState();
        List<String> bodies = List.of(field.body("\"\"", offerId), field.body("\"   \"", offerId),
                field.body("null", offerId), field.bodyWithoutDate(offerId));

        for (String body : bodies) {
            HttpResponse<String> response = sendBody(field, body);

            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(objectMapper.readTree(response.body())).as(body)
                    .isEqualTo(objectMapper.readTree(field.missingValueError()));
        }
        assertThat(databaseState()).isEqualTo(initialState);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "ORDER_CREATION, 2026-02-05T10:00", "ORDER_CREATION, 2026-02-05T10:00:00",
            "ORDER_CREATION, 2026-02-05T10:00:00.0", "ORDER_CREATION, 2026-02-05T10:00:00.000000000",
            "ORDER_UPDATE, 2026-02-05T10:00", "ORDER_UPDATE, 2026-02-05T10:00:00",
            "ORDER_UPDATE, 2026-02-05T10:00:00.000",
            "GUEST_ORDER_CREATION, 2026-02-05T10:00", "GUEST_ORDER_CREATION, 2026-02-05T10:00:00",
            "GUEST_ORDER_CREATION, 2026-02-05T10:00:00.000",
            "GUEST_ORDER_UPDATE, 2026-02-05T10:00", "GUEST_ORDER_UPDATE, 2026-02-05T10:00:00",
            "GUEST_ORDER_UPDATE, 2026-02-05T10:00:00.000",
            "ADMIN_APPOINTMENT_CREATION, 2026-02-05T10:00", "ADMIN_APPOINTMENT_CREATION, 2026-02-05T10:00:00",
            "ADMIN_APPOINTMENT_CREATION, 2026-02-05T10:00:00.000",
            "APPOINTMENT_MOVE, 2026-02-05T10:00", "APPOINTMENT_MOVE, 2026-02-05T10:00:00",
            "APPOINTMENT_MOVE, 2026-02-05T10:00:00.000"
    })
    void documentedDateTimeIsStoredAsSalonTime(DateInputField field, String start) throws Exception {
        HttpResponse<String> response = send(field, "\"" + start + "\"");

        assertThat(response.statusCode()).as(response.body()).isBetween(200, 204);
        assertThat(jdbc.queryForList("""
                SELECT CAST(visit_date AS CHAR) FROM user_order WHERE visit_date >= '2026-02-05'
                UNION ALL SELECT CAST(visit_date AS CHAR) FROM guest_order WHERE visit_date >= '2026-02-05'
                """, String.class)).singleElement().asString().startsWith("2026-02-05 10:00:00");
    }

    @Test
    void documentedCalendarDatesAreAccepted() throws Exception {
        assertThat(send(DateInputField.CALENDAR_SEARCH_FROM, "\"2026-02-05\"").statusCode()).isEqualTo(200);
        assertThat(send(DateInputField.CALENDAR_SEARCH_TO, "\"2026-02-05\"").statusCode()).isEqualTo(200);
        assertThat(sendBody(DateInputField.CALENDAR_SEARCH_FROM, """
                {"from":"2028-02-29","to":"2028-03-01"}""").statusCode()).isEqualTo(200);
    }

    /** These values are well-formed, so the booking rules reject them, not the JSON mapping. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            2026-02-05T10:00:30           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-02-05T10:07:00           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-02-05T10:00:00.5         | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-02-05T10:00:00.000000001 | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-02-05T00:00:00           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-02-05T23:59:59           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-03-29T02:30:00           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2026-10-25T02:30:00           | Wybierz przyszły termin zgodny z siatką godzin pracy salonu
            2028-02-29T10:00:00           | Rezerwacja jest możliwa maksymalnie do 31.12.2027.
            """)
    void wellFormedStartStillFollowsTheBookingRules(String start, String expectedMessage) throws Exception {
        HttpResponse<String> response = send(DateInputField.ORDER_CREATION, "\"" + start + "\"");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()).path("message").asString("")).isEqualTo(expectedMessage);
    }

    /** The JSON mapping reads these years, so they are rejected like any other start beyond the horizon. */
    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = {"CALENDAR_SEARCH_FROM", "CALENDAR_SEARCH_TO"})
    void yearAbove9999IsBeyondTheBookingHorizon(DateInputField field) throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        for (String start : List.of("9999-12-31T10:00", "+10000-01-01T10:00", "+999999999-12-31T10:00")) {
            assertRejectedWithMessage("Rezerwacja jest możliwa maksymalnie do 31.12.2027.",
                    send(field, "\"" + start + "\""));
        }
        assertThat(bookingState()).isEqualTo(initialState);
    }

    @ParameterizedTest
    @EnumSource(names = {"ORDER_CREATION", "GUEST_ORDER_CREATION"})
    void customerCannotBookInAYearBeforeTheCommonEra(DateInputField field) throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        for (String start : List.of("0001-01-01T10:00", "0000-01-01T10:00", "0000-02-29T10:00", "-0001-12-31T10:00",
                "-999999999-01-01T10:00")) {
            HttpResponse<String> response = send(field, "\"" + start + "\"");

            assertThat(response.statusCode()).as(start).isEqualTo(400);
            assertThat(objectMapper.readTree(response.body()).path(0).path("errorMessage").asString(""))
                    .isEqualTo("Data wizyty musi być w przyszłości");
        }
        assertThat(bookingState()).isEqualTo(initialState);
    }

    @ParameterizedTest
    @EnumSource(names = {"ORDER_UPDATE", "GUEST_ORDER_UPDATE", "ADMIN_APPOINTMENT_CREATION", "APPOINTMENT_MOVE"})
    void administratorCannotUseAYearBeforeTheCommonEra(DateInputField field) throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        for (String start : List.of("0001-01-01T10:00", "0000-01-01T10:00", "0000-02-29T10:00", "-0001-12-31T10:00",
                "-999999999-01-01T10:00")) {
            assertRejectedWithMessage("Wybierz przyszły termin zgodny z siatką godzin pracy salonu",
                    send(field, "\"" + start + "\""));
        }
        assertThat(bookingState()).isEqualTo(initialState);
    }

    /** The calendar has its own range of years. Each range below has a valid length. */
    @ParameterizedTest
    @CsvSource({
            "9999-12-31, +10000-01-01", "+10000-01-01, +10000-01-02", "+999999999-12-30, +999999999-12-31",
            "0999-12-31, 1000-01-01", "0000-02-28, 0000-02-29", "-0001-12-31, 0000-01-01",
            "-999999999-01-01, -999999999-01-02"
    })
    void calendarRejectsUnsupportedYears(String from, String to) throws Exception {
        assertRejectedWithMessage("Invalid range", sendBody(DateInputField.CALENDAR_SEARCH_FROM, """
                {"from":"%s","to":"%s"}""".formatted(from, to)));
    }

    @Test
    void calendarRejectsTheWidestReadableRange() throws Exception {
        assertRejectedWithMessage("Invalid range", sendBody(DateInputField.CALENDAR_SEARCH_FROM, """
                {"from":"-999999999-01-01","to":"+999999999-12-31"}"""));
    }

    /** At 12:00 UTC it is 13:00 in Warsaw. Neither UTC nor the JVM zone decides what is in the future. */
    @Test
    void startIsComparedWithTheCurrentTimeInWarsaw() throws Exception {
        HttpResponse<String> pastStart = send(DateInputField.ORDER_CREATION, "\"2026-01-16T12:30:00\"");

        assertThat(pastStart.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(pastStart.body())).isEqualTo(objectMapper.readTree("""
                [{"fieldName":"order","errorMessage":"Data wizyty musi być w przyszłości"}]"""));
        assertThat(send(DateInputField.ORDER_CREATION, "\"2026-01-16T13:15:00\"").statusCode()).isEqualTo(201);
    }

    /** The key is not consumed, so the client can correct the date and send the same key again. */
    @ParameterizedTest
    @ValueSource(strings = {"ORDER_CREATION", "GUEST_ORDER_CREATION", "ADMIN_APPOINTMENT_CREATION", "APPOINTMENT_MOVE"})
    void unreadableDateDoesNotUseUpTheIdempotencyKey(DateInputField field) throws Exception {
        Map<String, String> key = Map.of("Idempotency-Key", "corrected-date");
        String method = field.operation().split(" ")[0];
        String path = field.path(orderId, guestOrderId);

        HttpResponse<String> rejected = client.send(method, path, ADMIN,
                field.body("\"" + VALID_START + "Z\"", offerId), key);
        HttpResponse<String> corrected = client.send(method, path, ADMIN,
                field.body("\"2026-02-05T12:00:00\"", offerId), key);

        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(corrected.statusCode()).as(corrected.body()).isBetween(200, 201);
    }

    private HttpResponse<String> send(DateInputField field, String dateJson) throws IOException, InterruptedException {
        return sendBody(field, field.body(dateJson, offerId));
    }

    private HttpResponse<String> sendBody(DateInputField field, String body) throws IOException, InterruptedException {
        return client.send(field.operation().split(" ")[0], field.path(orderId, guestOrderId), ADMIN, body,
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private void assertRejectedWithMessage(String expectedMessage, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()).path("message").asString("")).isEqualTo(expectedMessage);
    }

    private JsonNode withoutTimestamp(HttpResponse<String> response) {
        JsonNode body = objectMapper.readTree(response.body());
        if (body instanceof ObjectNode error) {
            error.remove("timestamp");
        }
        return body;
    }

    /** Row checksums of every table a booking, edit or move can change, including keys and the audit log. */
    private List<Map<String, Object>> databaseState() {
        auditLogAwaiter.awaitCommittedEntries();
        return jdbc.queryForList("CHECKSUM TABLE user_order, guest_order, payment, payment_refund, appointment_slot, "
                + "idempotency_request, audit_logs");
    }

    /** Rejected administrator commands bind their idempotency key, so keys are not compared here. */
    private List<Map<String, Object>> bookingState() {
        auditLogAwaiter.awaitCommittedEntries();
        return jdbc.queryForList("CHECKSUM TABLE user_order, guest_order, payment, payment_refund, appointment_slot, "
                + "audit_logs");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
