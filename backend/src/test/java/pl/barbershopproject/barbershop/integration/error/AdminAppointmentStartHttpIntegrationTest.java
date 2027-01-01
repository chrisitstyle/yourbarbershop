package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;

/**
 * Requires administrator bookings to be rejected for an elapsed start before anything is saved.
 * The clock starts at 2026-01-16 13:00 in Europe/Warsaw, on a Friday within opening hours.
 */
class AdminAppointmentStartHttpIntegrationTest extends BaseIntegrationTest {

    private static final String OPERATION = "POST /admin/appointments";
    private static final String PATH = "/admin/appointments";
    private static final String UNAVAILABLE_START_MESSAGE =
            "Wybierz przyszły termin zgodny z siatką godzin pracy salonu";
    private static final String HORIZON_MESSAGE = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";
    private static final String KEY_CONFLICT_MESSAGE =
            "Idempotency-Key został już użyty dla innych danych żądania";
    private static final List<String> ELAPSED_STARTS = List.of(
            "-999999999-01-01T10:00", "-2026-02-05T10:00", "-0001-12-31T10:00", "0000-01-01T10:00", "0000-02-29T10:00",
            "0001-01-01T10:00", "2025-02-05T10:00", "2026-01-16T12:55", "2026-01-16T13:00");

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
    private CacheManager cacheManager;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    @MockitoSpyBean(name = "fixedClock")
    private Clock salonClock;

    @MockitoBean
    private EmailSenderService emailSender;

    /** Domain events published by any thread, including those of a transaction that is rolled back. */
    private final List<Object> publishedEvents = new CopyOnWriteArrayList<>();
    private final ApplicationListener<ApplicationEvent> eventRecorder = this::recordDomainEvent;

    private HttpApiClient client;
    private long offerId;
    private long customerId;

    @BeforeEach
    void setUp() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        customerId = queryForNumber("SELECT id_user FROM user WHERE email = 'johndoe@example.com'");
        applicationContext.addApplicationListener(eventRecorder);
    }

    @AfterEach
    void tearDown() {
        applicationContext.removeApplicationListener(eventRecorder);
        client.close();
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void elapsedStartIsRejectedWithoutSideEffects(boolean guest) throws Exception {
        ErrorResponseContract contract = new ErrorResponseContract(client, objectMapper);
        List<Map<String, Object>> initialState = bookingState();
        Cache orders = primedCache("orders");
        Cache guestOrders = primedCache("guestOrders");

        for (String start : ELAPSED_STARTS) {
            HttpResponse<String> response = book("elapsed" + start, start, guest);

            assertRejected(UNAVAILABLE_START_MESSAGE, response);
            assertThat(contract.differences(OPERATION, response)).isEmpty();
        }

        assertThat(bookingState()).isEqualTo(initialState);
        assertThat(publishedEvents).isEmpty();
        assertThat(orders.get("before-rejection", String.class)).isEqualTo("cached");
        assertThat(guestOrders.get("before-rejection", String.class)).isEqualTo("cached");
        verifyNoInteractions(emailSender);
        orders.evict("before-rejection");
        guestOrders.evict("before-rejection");
    }

    /** MySQL does not reuse an automatic ID after a rollback, so the first ID proves that no insert was attempted. */
    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void elapsedStartIsRejectedBeforeTheFirstInsert(boolean guest) throws Exception {
        assertRejected(UNAVAILABLE_START_MESSAGE, book("elapsed", "2025-02-05T10:00", guest));

        HttpResponse<String> booking = book("upcoming", "2026-01-16T13:05", guest);

        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
        assertThat(objectMapper.readTree(booking.body()).path("id").asString(""))
                .isEqualTo(guest ? "guest-order:1" : "order:1");
    }

    /** A rejected command binds its key to the submitted data. */
    @ParameterizedTest(name = "guest = {0}, start = {1}")
    @CsvSource({
            "false, 2026-01-16T13:00", "false, 2025-02-05T10:00", "false, 0000-02-29T10:00", "false, -2026-02-05T10:00",
            "true, 2026-01-16T13:00", "true, 2025-02-05T10:00", "true, 0000-02-29T10:00", "true, -2026-02-05T10:00"
    })
    void rejectedCommandKeepsItsKeyBoundToTheOriginalData(boolean guest, String start) throws Exception {
        assertRejected(UNAVAILABLE_START_MESSAGE, book("bound", start, guest));
        assertRejected(UNAVAILABLE_START_MESSAGE, book("bound", start, guest));
        assertKeyConflict(book("bound", "2026-02-05T10:00", guest));

        assertThat(jdbc.queryForList("SELECT status, resource_id, payment_id, completed_at FROM idempotency_request"))
                .singleElement().satisfies(request -> assertThat(request)
                        .containsEntry("status", "PROCESSING")
                        .containsEntry("resource_id", null)
                        .containsEntry("payment_id", null)
                        .containsEntry("completed_at", null));
        assertThat(bookingCount()).isZero();
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void completedBookingIsReplayedAfterItsStartHasPassed(boolean guest) throws Exception {
        String start = "2026-01-16T14:00";
        HttpResponse<String> original = book("completed", start, guest);
        assertThat(original.statusCode()).as(original.body()).isEqualTo(201);

        moveClockTo("2026-01-16T15:00");
        List<Map<String, Object>> stateBeforeReplay = bookingState();
        HttpResponse<String> replay = book("completed", start, guest);

        assertThat(replay.statusCode()).as(replay.body()).isEqualTo(201);
        assertThat(replay.body()).isEqualTo(original.body());
        assertThat(replay.headers().firstValue("Location")).isEqualTo(original.headers().firstValue("Location"));
        assertKeyConflict(book("completed", "2026-02-05T10:00", guest));
        assertRejected(UNAVAILABLE_START_MESSAGE, book("new-command", start, guest));
        assertThat(bookingState()).isEqualTo(stateBeforeReplay);
        assertThat(bookingCount()).isEqualTo(1);
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void upcomingStartIsBookedAndConfirmedOnce(boolean guest) throws Exception {
        HttpResponse<String> booking = book("upcoming", "2026-01-16T13:05", guest);

        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
        assertThat(bookingCount()).isEqualTo(1);
        assertThat(publishedEvents).isNotEmpty();
        verify(emailSender, timeout(3000)).sendHtmlEmail(
                eq(guest ? "anna@example.com" : "johndoe@example.com"), anyString(), anyString(), anyString());
    }

    @ParameterizedTest(name = "guest = {0}")
    @ValueSource(booleans = {false, true})
    void startBeyondTheHorizonKeepsItsOwnError(boolean guest) throws Exception {
        List<Map<String, Object>> initialState = bookingState();

        for (String start : List.of("2028-01-01T10:00", "9999-12-31T10:00", "+10000-01-01T10:00")) {
            assertRejected(HORIZON_MESSAGE, book("horizon" + start, start, guest));
        }
        assertThat(bookingState()).isEqualTo(initialState);
    }

    /** The check keeps its place after the offer and customer lookups, so these errors still take precedence. */
    @Test
    void missingOfferOrCustomerIsReportedBeforeAnElapsedStart() throws Exception {
        String start = "2025-02-05T10:00";

        assertThat(send("missing-offer", body(start, offerId + 1, guestCustomer())).statusCode()).isEqualTo(404);
        assertThat(send("missing-customer", body(start, offerId, registeredCustomer(customerId + 1000))).statusCode())
                .isEqualTo(404);
        assertThat(bookingCount()).isZero();
    }

    private void recordDomainEvent(ApplicationEvent event) {
        if (event instanceof PayloadApplicationEvent<?> payloadEvent
                && payloadEvent.getPayload().getClass().getPackageName().startsWith("pl.barbershopproject")) {
            publishedEvents.add(payloadEvent.getPayload());
        }
    }

    private Cache primedCache(String name) {
        Cache cache = Objects.requireNonNull(cacheManager.getCache(name));
        cache.put("before-rejection", "cached");
        await().untilAsserted(() ->
                assertThat(cache.get("before-rejection", String.class)).isEqualTo("cached"));
        return cache;
    }

    private void moveClockTo(String salonTime) {
        Instant now = LocalDateTime.parse(salonTime).atZone(BUSINESS_ZONE).toInstant();
        doReturn(now).when(salonClock).instant();
        doReturn(Clock.fixed(now, BUSINESS_ZONE)).when(salonClock).withZone(BUSINESS_ZONE);
    }

    private HttpResponse<String> book(String key, String start, boolean guest) throws IOException, InterruptedException {
        return send(key, body(start, offerId, guest ? guestCustomer() : registeredCustomer(customerId)));
    }

    private HttpResponse<String> send(String key, String body) throws IOException, InterruptedException {
        return client.send("POST", PATH, ADMIN, body, Map.of("Idempotency-Key", key));
    }

    private static String body(String start, long offerId, String customer) {
        return """
                {"offerId":%d,"start":"%s","sendConfirmation":true,"customer":%s}
                """.formatted(offerId, start, customer);
    }

    private static String guestCustomer() {
        return """
                {"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700","email":"anna@example.com"}""";
    }

    private static String registeredCustomer(long userId) {
        return """
                {"type":"REGISTERED","userId":%d}""".formatted(userId);
    }

    private void assertRejected(String expectedMessage, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
        assertThat(error.path("message").asString("")).isEqualTo(expectedMessage);
        assertThat(error.path("status").asString("")).isEqualTo("BAD_REQUEST");
    }

    private void assertKeyConflict(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(objectMapper.readTree(response.body()).path("message").asString(""))
                .isEqualTo(KEY_CONFLICT_MESSAGE);
    }

    /** Row checksums of every table a booking changes, except for the idempotency keys checked separately. */
    private List<Map<String, Object>> bookingState() {
        return jdbc.queryForList(
                "CHECKSUM TABLE user_order, guest_order, payment, payment_refund, appointment_slot, audit_logs");
    }

    private long bookingCount() {
        return queryForNumber("SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
