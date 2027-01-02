package pl.barbershopproject.barbershop.integration.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import pl.barbershopproject.barbershop.config.JwtService;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@RecordApplicationEvents
class AdminAppointmentCreationIntegrationTest extends BaseIntegrationTest {
    private static final String PATH = "/admin/appointments";
    private static final String HORIZON_MESSAGE = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";
    private static final LocalDate LAST_DAY = LocalDate.of(2027, 12, 31);
    private static final String GUEST = """
            {"type":"GUEST","firstName":"Alicja","lastName":"Kowal","phone":"500600700","email":null}
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private CacheManager cacheManager;
    @Autowired private ApplicationEvents applicationEvents;
    @MockitoBean private EmailSenderService email;
    private MockMvc mvc;
    private long offerId;
    private long customerId;
    private long adminId;
    private LocalDate monday;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        offerId = jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind = 'dreadlocks'", Long.class);
        adminId = userId("admin@test.com");
        customerId = userId("johndoe@example.com");
        monday = LocalDate.now(clock.withZone(BUSINESS_ZONE)).plusWeeks(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        jdbc.update("UPDATE offer SET duration_minutes = 35, buffer_minutes = 10 WHERE id_offer = ?", offerId);
    }

    @Test
    @Timeout(30)
    void streamOnlyShowsCommittedChangesOnce(@LocalServerPort int port, @Autowired JwtService jwt) throws Exception {
        String stream = PATH + "/calendar/stream";
        mvc.perform(get(stream)).andExpect(status().isUnauthorized());
        mvc.perform(get(stream).with(customer())).andExpect(status().isForbidden());

        var request = calendarStream(port, jwt);
        try (var client = HttpClient.newHttpClient();
             var lines = client.send(request, HttpResponse.BodyHandlers.ofLines()).body()) {
            var reader = lines.iterator();
            assertThat(reader.next()).isEqualTo("event:ready");
            String path = booked("09:05", GUEST);
            booked("09:05", GUEST);
            mvc.perform(create("outside-live", payload(LAST_DAY.plusDays(1), "12:05", registered(), true)).with(admin()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
            mvc.perform(post(path).with(admin()).header("Idempotency-Key", "outside-move-live")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                    {"newStart":"2028-01-01T12:05:00","expectedVersion":0,"sendNotification":true}
                                    """))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
            for (int i = 0; i < 2; i++) {
                mvc.perform(move(path, "move-live", "09:10", 0).with(admin())).andExpect(status().isOk());
            }
            mvc.perform(move(path, "stale-live", "11:00", 0).with(admin())).andExpect(status().isConflict());
            booked("11:00", registered());
            assertThat(nextChange(reader)).contains("CREATED", "guest-order:", "09:50:00")
                    .doesNotContain("Alicja", "Kowal", "500600700", "email", "stripe");
            assertThat(nextChange(reader)).contains("RESCHEDULED", "\"version\":1", "09:05:00", "09:10:00", "09:55:00");
            assertThat(nextChange(reader)).contains("CREATED", "order:", "11:00:00");
        }
    }

    private HttpRequest calendarStream(int port, JwtService jwt) {
        var adminPrincipal = new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN);
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PATH + "/calendar/stream"))
                .header("Authorization", "Bearer " + jwt.generateAccessToken(adminPrincipal))
                .header("Accept", "text/event-stream").build();
    }

    private String nextChange(java.util.Iterator<String> reader) {
        while (reader.hasNext()) {
            var line = reader.next();
            if (line.startsWith("data:{")) return line;
        }
        throw new AssertionError("Stream closed before change");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void adminCommandsAcceptLegacyKeysAndKeepDistinctReplaySemantics(
            boolean guest, @Autowired IdempotencyRequestHasher hasher, @Autowired IdempotencyRequestManager requests)
            throws Exception {
        String orderType = guest ? "guest-order" : "order";
        String customer = guest ? GUEST : registered();
        String body = payload("09:05", customer, false);
        String idempotencyKey = "legacy-admin-key";

        // Use the pre-extraction field order and the same key in two independent operation scopes.
        LocalDateTime start = monday.atTime(9, 5);
        String creationHash = guest
                ? hasher.hash(offerId, start, false, "GUEST", null, "Alicja", "Kowal", "500600700", null)
                : hasher.hash(offerId, start, false, "REGISTERED", customerId, null, null, null, null);
        requests.registerAdminAppointment(idempotencyKey, creationHash, adminId);

        String location = mvc.perform(create(idempotencyKey, body).with(admin()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.start").value(monday + "T09:05:00"))
                .andReturn().getResponse().getHeader("Location");

        long orderId = guest ? units().getFirst().guestId() : units().getFirst().orderId();
        assertThat(location).isEqualTo(PATH + "/calendar/" + orderType + "/" + orderId);

        String path = PATH + "/" + orderType + "/" + orderId + "/reschedule";
        String moveHash = hasher.hash(orderType, orderId, monday.atTime(10, 5), 0L, false);
        requests.registerRescheduling(idempotencyKey, moveHash, adminId);

        String moved = mvc.perform(move(path, idempotencyKey, "10:05", 0, false).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.version").value(1))
                .andReturn().getResponse().getContentAsString();

        mvc.perform(move(path, "later-move", "11:05", 1, false).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        List<Unit> finalUnits = units();

        // Creation reads the current appointment, whereas a move replays the original JSON.
        mvc.perform(create(idempotencyKey, body).with(admin()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", location))
                .andExpect(jsonPath("$.start").value(monday + "T11:05:00"));

        mvc.perform(move(path, idempotencyKey, "10:05", 0, false).with(admin()))
                .andExpect(status().isOk()).andExpect(content().json(moved));

        mvc.perform(move(path, idempotencyKey, "10:05", 0, true).with(admin())).andExpect(status().isConflict());

        assertThat(units()).hasSize(9).isEqualTo(finalUnits);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Long.class)).isOne();
        assertThat(jdbc.queryForList("""
                SELECT request_hash FROM idempotency_request
                WHERE idempotency_key = ? AND owner_user_id = ? AND status = 'COMPLETED'
                """, String.class, idempotencyKey, adminId)).containsExactlyInAnyOrder(creationHash, moveHash);
        verifyNoInteractions(email);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void guestCacheIsClearedForGuestCreationAndAllMovesIncludingReplay(boolean guest) throws Exception {
        Cache guestOrders = Objects.requireNonNull(cacheManager.getCache("guestOrders"));
        String idempotencyKey = "admin-guest-cache";
        String body = payload("09:05", guest ? GUEST : registered(), false);

        primeGuestCache(guestOrders, idempotencyKey, "before-create");
        String location = mvc.perform(create(idempotencyKey, body).with(admin()))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        assertGuestCache(guestOrders, idempotencyKey, guest ? null : "before-create");

        String path = location.replace("/calendar/", "/") + "/reschedule";
        primeGuestCache(guestOrders, idempotencyKey, "before-move");
        mvc.perform(move(path, idempotencyKey, "10:05", 0, false).with(admin())).andExpect(status().isOk());
        assertGuestCache(guestOrders, idempotencyKey, null);

        primeGuestCache(guestOrders, idempotencyKey, "before-later-move");
        mvc.perform(move(path, "later-move", "11:05", 1, false).with(admin())).andExpect(status().isOk());
        assertGuestCache(guestOrders, idempotencyKey, null);

        primeGuestCache(guestOrders, idempotencyKey, "before-replay");
        mvc.perform(create(idempotencyKey, body).with(admin())).andExpect(status().isCreated());
        assertGuestCache(guestOrders, idempotencyKey, guest ? null : "before-replay");

        primeGuestCache(guestOrders, idempotencyKey, "before-move-replay");
        mvc.perform(move(path, idempotencyKey, "10:05", 0, false).with(admin())).andExpect(status().isOk());
        assertGuestCache(guestOrders, idempotencyKey, null);

        primeGuestCache(guestOrders, idempotencyKey, "before-conflict");
        mvc.perform(move(path, idempotencyKey, "10:05", 0, true).with(admin())).andExpect(status().isConflict());
        assertGuestCache(guestOrders, idempotencyKey, "before-conflict");
        guestOrders.evictIfPresent(idempotencyKey);
    }

    private void primeGuestCache(Cache cache, String cacheKey, String marker) {
        cache.put(cacheKey, marker);
        assertGuestCache(cache, cacheKey, marker);
    }

    private void assertGuestCache(Cache cache, String cacheKey, String expected) {
        // Spring Data Redis may defer both writes and cache-wide eviction.
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(cache.get(cacheKey, String.class)).isEqualTo(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"expectedVersion\":0}",
            "{\"newStart\":\"2026-02-02T09:05:00\"}",
            "{\"newStart\":\"2026-02-02T09:05:00\",\"expectedVersion\":-1}"
    })
    void invalidMoveIsRejectedBeforeKeyRegistration(String body) throws Exception {
        mvc.perform(post(PATH + "/order/1/reschedule").with(admin())
                        .header("Idempotency-Key", "invalid-move")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class)).isZero();
    }

    @Test
    void moveRequiresAdministratorAndAValidKeyBeforeRegistration() throws Exception {
        String path = PATH + "/order/1/reschedule";

        mvc.perform(move(path, "anonymous", "10:05", 0)).andExpect(status().isUnauthorized());
        mvc.perform(move(path, "customer", "10:05", 0).with(customer())).andExpect(status().isForbidden());
        mvc.perform(move(path, " ", "10:05", 0).with(admin())).andExpect(status().isBadRequest());
        mvc.perform(create(" ", payload("09:05", GUEST, false)).with(admin())).andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"order", "guest-order"})
    void replaysStoredMoveFromBeforeResponseExtraction(
            String orderType,
            @Autowired IdempotencyRequestHasher hasher,
            @Autowired IdempotencyRequestManager requests,
            @Autowired TransactionTemplate transactions
    ) throws Exception {
        String idempotencyKey = "legacy-move-response";
        String requestHash = hasher.hash(orderType, 1L, monday.atTime(10, 5), 0L, false);
        long requestId = requests.registerRescheduling(idempotencyKey, requestHash, adminId);

        // Seed the previous JSON format directly, without using the current response serializer.
        String storedResponse = """
                {
                  "id": "%1$s:1", "end": "%2$sT10:40:00", "start": "%2$sT10:05:00",
                  "version": 1, "blockedUntil": "%2$sT10:50:00", "previousStart": "%2$sT09:05:00"
                }
                """.formatted(orderType, monday);
        transactions.executeWithoutResult(status -> requests.completeRescheduling(requestId, storedResponse));

        String path = PATH + "/" + orderType + "/1/reschedule";
        mvc.perform(move(path, idempotencyKey, "10:05", 0, false).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json(storedResponse, JsonCompareMode.STRICT));

        assertThat(units()).isEmpty();
        verifyNoInteractions(email);
    }

    @Test
    void commandOpenApiKeepsRequestAndResponseSchemas(@Autowired ObjectMapper json) throws Exception {
        JsonNode docs = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode paths = docs.path("paths");
        JsonNode schemas = docs.path("components").path("schemas");

        JsonNode creation = paths.path(PATH).path("post");
        JsonNode customerSearch = paths.path(PATH + "/customers/search").path("post");
        JsonNode move = paths.path(PATH + "/{type}/{id}/reschedule").path("post");

        assertThat(creation.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/AdminAppointmentCreationRequest");
        assertThat(creation.at("/responses/201/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/CreatedAppointment");

        assertThat(customerSearch.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/CustomerSearch");
        assertThat(customerSearch.at("/responses/200/content/application~1json/schema/items/$ref").asString())
                .isEqualTo("#/components/schemas/CustomerMatch");

        assertThat(move.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/Request");
        assertThat(move.at("/responses/200/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/Result");

        JsonNode request = schemas.path("Request");
        assertThat(request.path("properties").propertyNames())
                .containsExactlyInAnyOrder("newStart", "expectedVersion", "sendNotification");
        assertThat(request.path("required").values()).extracting(JsonNode::asString)
                .containsExactlyInAnyOrder("newStart", "expectedVersion", "sendNotification");
        assertSalonLocalDateTime(request.at("/properties/newStart"));
        assertThat(request.at("/properties/expectedVersion/format").asString()).isEqualTo("int64");
        assertThat(request.at("/properties/sendNotification/type").asString()).isEqualTo("boolean");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cashBookingRemainsAvailableFiveMinutesBeforeTheVisit(boolean guest) throws Exception {
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        String customer = guest ? GUEST : registered();
        String request = payload(today, "13:05", customer, false);

        mvc.perform(create("last-minute-admin", request).with(admin()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"));

        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment WHERE payment_method = 'GOTOWKA'
                    AND payment_status = 'NIE_WYMAGANA' AND checkout_hold_until IS NULL
                """, Long.class)).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bookingChannelDeterminesOfferLockAndAuditActorForBothCustomerTypes(boolean guest) throws Exception {
        mvc.perform(publicBooking(guest, "09:05")).andExpect(status().isBadRequest());

        var adminBooking = SqlStatementRecorder.measure(() -> mvc.perform(
                        create("admin-booking", payload("09:05", guest ? GUEST : registered(), false)).with(admin()))
                .andExpect(status().isCreated()));

        var customerBooking = SqlStatementRecorder.measure(() -> mvc.perform(publicBooking(guest, "10:15"))
                .andExpect(status().isCreated()));

        assertThat(adminBooking.statements()).filteredOn(sql -> sql.contains(" from offer "))
                .singleElement().asString().containsAnyOf("for share", "lock in share mode");
        assertThat(customerBooking.statements()).filteredOn(sql -> sql.contains(" from offer "))
                .singleElement().asString().doesNotContain("for share", "lock in share mode", "for update");

        ActionType creation = guest ? ActionType.GUEST_ORDER_CREATED : ActionType.ORDER_CREATED;
        assertThat(applicationEvents.stream(AuditEvent.class)
                .filter(event -> event.action() == creation)
                .map(AuditEvent::actorEmail))
                .containsExactly("admin@test.com", guest ? "guest@example.com" : "johndoe@example.com");
    }

    private MockHttpServletRequestBuilder publicBooking(boolean guest, String time) {
        String body = guest ? """
                {"firstname":"Alicja","lastname":"Kowal","phonenumber":"500600700","email":"guest@example.com",
                 "idOffer":%d,"visitDate":"%sT%s:00","paymentMethod":"GOTOWKA"}
                """ : """
                {"idOffer":%d,"visitDate":"%sT%s:00","paymentMethod":"GOTOWKA"}
                """;

        var request = post(guest ? "/guestorders" : "/orders")
                .header("Idempotency-Key", "public-booking-" + time)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(offerId, monday, time));
        return guest ? request : request.with(customer());
    }

    @Test
    void guestWithoutEmailUsesRealDurationBufferAndDurableKey() throws Exception {
        var body = payload("09:05", GUEST, true);
        var first = mvc.perform(create("same-key", body).with(admin()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.start").value(monday + "T09:05:00"))
                .andExpect(jsonPath("$.end").value(monday + "T09:40:00"))
                .andExpect(jsonPath("$.blockedUntil").value(monday + "T09:50:00"))
                .andExpect(jsonPath("$.bookedPrice").value(25.50))
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"))
                .andReturn();
        mvc.perform(create("same-key", body).with(admin())).andExpect(status().isCreated())
                .andExpect(content().json(first.getResponse().getContentAsString()));
        mvc.perform(create("same-key", payload("10:05", registered(), true)).with(admin()))
                .andExpect(status().isConflict());
        mvc.perform(create("buffer-key", payload("09:45", registered(), false)).with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
        mvc.perform(create("buffer-key", payload("10:00", GUEST, false)).with(admin()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guest_order WHERE email IS NULL", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM idempotency_request WHERE idempotency_key = 'same-key'",
                String.class)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_order", Integer.class)).isZero();
        verifyNoInteractions(email);
    }

    @Test
    void registeredConfirmationIsSentOnceAndHoursRespectSurfaceGrid() throws Exception {
        var body = payload("10:05", registered(), true);
        var orders = Objects.requireNonNull(cacheManager.getCache("orders"));
        orders.put("cached-before-admin-creation", "stale");
        mvc.perform(create("registered", body).with(admin())).andExpect(status().isCreated());
        assertThat(orders.get("cached-before-admin-creation")).isNull();
        mvc.perform(create("registered", body).with(admin())).andExpect(status().isCreated());
        verify(email, after(500).times(1)).sendHtmlEmail(eq("johndoe@example.com"), anyString(), anyString(), anyString());
        mvc.perform(get(PATH + "/availability").param("date", monday.toString()).param("offerId", String.valueOf(offerId))
                        .param("includeNext", "true").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intervalMinutes").value(5))
                .andExpect(jsonPath("$.nearest.time").value("09:00"));
        mvc.perform(get("/appointments/availability").param("date", monday.toString()).param("offerId", String.valueOf(offerId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intervalMinutes").value(15));
        mvc.perform(create("unaligned", payload("13:07", registered(), false)).with(admin()))
                .andExpect(status().isBadRequest());
        jdbc.update("DELETE FROM offer WHERE id_offer = ?", offerId);
        mvc.perform(create("removed-offer", payload("13:10", registered(), false)).with(admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void deniesNonAdminsAndKeepsSearchResponseMinimal() throws Exception {
        mvc.perform(create("anonymous", payload("09:05", GUEST, false))).andExpect(status().isUnauthorized());
        mvc.perform(create("user", payload("09:05", GUEST, false)).with(customer())).andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/customers/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"johndoe@example.com\"}").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].displayName").value("John Doe"))
                .andExpect(jsonPath("$[0].email").doesNotExist()).andExpect(jsonPath("$[0].canNotify").value(true));
        mvc.perform(post(PATH + "/customers/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"TestAdmin\"}").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void adminAndPublicBookingCannotReserveOverlappingBuffers() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var adminAttempt = workers.submit(() -> {
                start.await();
                return mvc.perform(create("admin-race", payload("09:05", GUEST, false)).with(admin()))
                        .andReturn().getResponse().getStatus();
            });
            var customerAttempt = workers.submit(() -> {
                start.await();
                return mvc.perform(post("/orders").with(customer()).header("Idempotency-Key", "public-race")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"idOffer":%d,"visitDate":"%sT09:45:00","paymentMethod":"GOTOWKA"}
                                        """.formatted(offerId, monday)))
                        .andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertThat(new int[]{adminAttempt.get(20, TimeUnit.SECONDS), customerAttempt.get(20, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
    }

    @Test
    void simultaneousAdminRetriesReturnOneBooking() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> booking = () -> {
                start.await();
                return mvc.perform(create("simultaneous", payload("09:05", GUEST, false)).with(admin()))
                        .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
            };
            var first = workers.submit(booking);
            var second = workers.submit(booking);
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isNotNull().isEqualTo(second.get(20, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
    }

    private String booked(String time, String customer) throws Exception {
        String location = mvc.perform(create("booking-" + time.replace(":", ""), payload(time, customer, false)).with(admin()))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        return location.replace("/calendar/", "/") + "/reschedule";
    }

    private MockHttpServletRequestBuilder move(String path, String idempotencyKey, String time, int version) {
        return move(path, idempotencyKey, time, version, true);
    }

    private MockHttpServletRequestBuilder move(
            String path, String idempotencyKey, String time, int version, boolean sendNotification) {
        return post(path).header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"newStart":"%sT%s:00","expectedVersion":%d,"sendNotification":%b}
                """.formatted(monday, time, version, sendNotification));
    }

    /** Simulates a historical order without deleting the account or its dependent records. */
    private long detachUserFromOnlyRegisteredOrder() {
        long orderId = jdbc.queryForObject("SELECT id_order FROM user_order", Long.class);
        assertThat(jdbc.update("UPDATE user_order SET id_user = NULL WHERE id_order = ?", orderId)).isOne();
        return orderId;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void movesWithoutLinkedUserKeepPaymentAndSkipNotification(
            boolean sendNotification, @Autowired ObjectMapper json) throws Exception {
        String path = booked("09:05", registered());
        long orderId = detachUserFromOnlyRegisteredOrder();
        var payment = jdbc.queryForMap("SELECT * FROM payment WHERE id_order = ?", orderId);
        assertThat(payment).containsEntry("payment_method", "GOTOWKA").containsEntry("payment_status", "NIE_WYMAGANA");

        mvc.perform(get(path + "/availability").param("date", monday.toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.starts", hasItem(monday + "T09:15:00")));
        String response = mvc.perform(move(path, "missing-user", "09:15", 0, sendNotification).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.start").value(monday + "T09:15:00"))
                .andReturn().getResponse().getContentAsString();
        List<Unit> movedUnits = units();
        mvc.perform(move(path, "missing-user", "09:15", 0, sendNotification).with(admin()))
                .andExpect(status().isOk()).andExpect(content().json(response));

        assertThat(jdbc.queryForObject("SELECT visit_date FROM user_order WHERE id_order = ?",
                LocalDateTime.class, orderId)).isEqualTo(monday.atTime(9, 15));
        assertThat(jdbc.queryForObject("SELECT version FROM user_order WHERE id_order = ?", Long.class, orderId)).isOne();
        assertThat(jdbc.queryForMap("SELECT * FROM payment WHERE id_order = ?", orderId)).isEqualTo(payment);
        assertThat(units()).isEqualTo(movedUnits).hasSize(9);
        for (int i = 0; i < movedUnits.size(); i++) {
            Unit unit = movedUnits.get(i);
            assertThat(unit.orderId()).isEqualTo(orderId);
            assertThat(unit.start()).isEqualTo(monday.atTime(9, 15).plusMinutes(5L * i));
        }

        assertNotificationAudit(json, ActionType.ORDER_UPDATED, false);
        assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
        verifyNoInteractions(email);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void guestMoveWithoutEmailSkipsNotification(boolean sendNotification, @Autowired ObjectMapper json)
            throws Exception {
        String path = booked("09:05", GUEST);

        mvc.perform(move(path, "missing-email", "09:15", 0, sendNotification).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        assertNotificationAudit(json, ActionType.GUEST_ORDER_UPDATED, false);
        assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
        verifyNoInteractions(email);
    }

    @Test
    void missingUserDoesNotOverrideMissingPaymentRestrictions() throws Exception {
        String path = booked("09:05", registered());
        List<Unit> original = units();
        long orderId = detachUserFromOnlyRegisteredOrder();
        assertThat(jdbc.update("DELETE FROM payment WHERE id_order = ?", orderId)).isOne();

        mvc.perform(get(path + "/availability").param("date", monday.toString()).with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_NOT_ELIGIBLE"));
        mvc.perform(move(path, "missing-payment", "09:15", 0).with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_NOT_ELIGIBLE"));

        assertThat(units()).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT version FROM user_order WHERE id_order = ?", Long.class, orderId)).isZero();
        assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
        verifyNoInteractions(email);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void moveNotifiesAnExistingRecipientOnlyWhenRequested(
            boolean guest, boolean sendNotification, @Autowired ObjectMapper json) throws Exception {
        String guestWithEmail = """
                {"type":"GUEST","firstName":"Alicja","lastName":"Kowal","phone":"500600700","email":"guest@example.com"}
                """;
        String path = booked("09:05", guest ? guestWithEmail : registered());
        String recipient = guest ? "guest@example.com" : "johndoe@example.com";

        mvc.perform(move(path, "known-recipient", "09:15", 0, sendNotification).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));

        ActionType action = guest ? ActionType.GUEST_ORDER_UPDATED : ActionType.ORDER_UPDATED;
        assertNotificationAudit(json, action, sendNotification);

        if (sendNotification) {
            assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class))
                    .extracting(AppointmentRescheduledEvent::email).containsExactly(recipient);
            verify(email, timeout(3000)).sendHtmlEmail(
                    eq(recipient), eq("Zmiana terminu wizyty"), anyString(), anyString());
        } else {
            assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
            verifyNoInteractions(email);
        }
    }

    private void assertNotificationAudit(ObjectMapper json, ActionType action, boolean expected) {
        var updates = applicationEvents.stream(AuditEvent.class)
                .filter(event -> event.action() == action)
                .toList();
        assertThat(updates).hasSize(1);

        AuditEvent update = updates.getFirst();
        JsonNode auditDetails = json.readTree(update.detailsJson());
        JsonNode notificationRequested = auditDetails.get("notificationRequested");

        assertThat(notificationRequested).isNotNull();
        assertThat(notificationRequested.isBoolean()).isTrue();
        assertThat(notificationRequested.booleanValue()).isEqualTo(expected);
        assertThat(auditDetails.has("shouldSendNotification")).isFalse();

        // The listener persists the JSON asynchronously after commit.
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            List<String> storedDetails = jdbc.queryForList("""
                    SELECT details FROM audit_logs
                    WHERE action = ? AND entity_id = ?
                    """, String.class, action.name(), update.entityId());

            assertThat(storedDetails).hasSize(1);
            assertThat(json.readTree(storedDetails.getFirst())).isEqualTo(auditDetails);
        });
    }

    @Test
    @Timeout(30)
    void missingUserMovePublishesOnlyTheCommittedRetry(@LocalServerPort int port, @Autowired JwtService jwt)
            throws Exception {
        String path = booked("09:05", registered());
        long orderId = detachUserFromOnlyRegisteredOrder();
        String other = booked("11:00", GUEST);
        List<Unit> original = units();

        try (var client = HttpClient.newHttpClient();
             var lines = client.send(calendarStream(port, jwt), HttpResponse.BodyHandlers.ofLines()).body()) {
            var reader = lines.iterator();
            assertThat(reader.next()).isEqualTo("event:ready");
            mvc.perform(move(path, "retry-missing-user", "10:20", 0).with(admin()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
            assertThat(units()).isEqualTo(original);
            assertThat(jdbc.queryForObject("SELECT version FROM user_order", Long.class)).isZero();

            mvc.perform(move(other, "release", "12:00", 0).with(admin())).andExpect(status().isOk());
            for (int attempt = 0; attempt < 2; attempt++) {
                mvc.perform(move(path, "retry-missing-user", "10:20", 0).with(admin()))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
            }
            // A subsequent booking bounds the stream so a duplicate move cannot go unnoticed.
            booked("15:00", GUEST);
            assertThat(nextChange(reader)).contains("RESCHEDULED", "guest-order:", "12:00:00");
            assertThat(nextChange(reader)).contains("RESCHEDULED", "order:" + orderId, "09:05:00", "10:20:00");
            assertThat(nextChange(reader)).contains("CREATED", "15:00:00");
        }
        assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
        verifyNoInteractions(email);
    }

    @Test
    void reschedulingRetainsOwnSlotsAndReplaysOriginalResponseEvenAfterAnotherMove() throws Exception {
        String path = booked("09:05", GUEST);
        jdbc.update("UPDATE offer SET duration_minutes=60, buffer_minutes=0 WHERE id_offer=?", offerId);
        mvc.perform(get(path + "/availability").param("date", monday.toString()).param("includeNext","true").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.durationMinutes").value(35))
                .andExpect(jsonPath("$.starts", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(monday + "T09:05:00"))));
        mvc.perform(move(path, "unchanged", "09:05", 0).with(admin())).andExpect(status().isBadRequest());
        var first = mvc.perform(move(path, "first", "09:15", 0).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.blockedUntil").value(monday + "T10:00:00"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(move(path, "first", "10:00", 0).with(admin())).andExpect(status().isConflict());
        mvc.perform(move(path, "second", "10:00", 0).with(admin())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_STALE"));
        mvc.perform(move(path, "third", "10:00", 1).with(admin())).andExpect(status().isOk());
        mvc.perform(move(path, "first", "09:15", 0).with(admin())).andExpect(status().isOk()).andExpect(content().json(first));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT version FROM guest_order", Long.class)).isEqualTo(2L);
        assertThat(applicationEvents.stream(AppointmentRescheduledEvent.class)).isEmpty();
        verifyNoInteractions(email);
    }

    @Test
    void rollbackOnBufferConflictKeepsOriginalAndRetrySendsOnlyOnce() throws Exception {
        String path = booked("09:05", registered());
        String other = booked("11:00", GUEST);
        mvc.perform(move(path, "rollback", "10:20", 0).with(customer())).andExpect(status().isForbidden());
        mvc.perform(move(path, "rollback", "10:20", 0).with(admin())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE visit_date < ?",
                Integer.class, monday.atTime(10,0))).isEqualTo(9);
        mvc.perform(move(other, "release", "12:00", 0).with(admin())).andExpect(status().isOk());
        for (int i=0; i<2; i++) mvc.perform(move(path, "rollback", "10:20", 0).with(admin())).andExpect(status().isOk());
        verify(email, after(500).times(1)).sendHtmlEmail(eq("johndoe@example.com"), eq("Zmiana terminu wizyty"), anyString(), anyString());
    }

    @Test
    void publicAvailabilityAndCalendarKeepExistingOpenApiSchemaReferences(@Autowired ObjectMapper json) throws Exception {
        JsonNode docs = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode paths = docs.path("paths");
        JsonNode schemas = docs.path("components").path("schemas");

        assertThat(responseReference(paths, "/appointments/availability"))
                .isEqualTo("#/components/schemas/AppointmentAvailability");
        assertThat(responseReference(paths, "/appointments/availability/monthly"))
                .isEqualTo("#/components/schemas/MonthlyAppointmentAvailability");
        assertThat(schemas.at("/AppointmentAvailability/properties/slots/items/$ref").asString())
                .isEqualTo("#/components/schemas/Slot");
        assertThat(schemas.at("/NextAvailability/properties/slot/$ref").asString())
                .isEqualTo("#/components/schemas/Start");
        assertThat(schemas.at("/Day/properties/status/enum").values())
                .extracting(JsonNode::asString)
                .containsExactly("PAST", "CLOSED", "FULL", "LIMITED", "AVAILABLE");

        assertThat(responseReference(paths, PATH + "/calendar"))
                .isEqualTo("#/components/schemas/AppointmentCalendarResponse");
        assertThat(paths.path(PATH + "/calendar/search").at("/post/responses/200/content")
                .path("application/json").at("/schema/$ref").asString())
                .isEqualTo("#/components/schemas/SearchResponse");
        for (String schema : List.of("AppointmentCalendarResponse", "SearchResponse")) {
            JsonNode fields = schemas.path(schema).path("properties");
            assertThat(fields.at("/openingHours/additionalProperties/$ref").asString())
                    .isEqualTo("#/components/schemas/OpeningHours");
            assertThat(fields.at("/appointments/items/$ref").asString()).isEqualTo("#/components/schemas/Visit");
        }
    }

    @Test
    void availabilityOpenApiKeepsExistingResponseReferencesAndTypes(@Autowired ObjectMapper json) throws Exception {
        JsonNode docs = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode paths = docs.path("paths");
        JsonNode schemas = docs.path("components").path("schemas");

        assertThat(responseReference(paths, PATH + "/availability")).isEqualTo("#/components/schemas/AdminAvailability");
        assertThat(responseReference(paths, PATH + "/{type}/{id}/reschedule/availability"))
                .isEqualTo("#/components/schemas/MoveAvailability");
        JsonNode adminFields = schemas.path("AdminAvailability").path("properties");
        assertThat(adminFields.propertyNames()).containsExactlyInAnyOrder(
                "offerId", "date", "timeZone", "intervalMinutes", "closed", "slots", "nearest");
        assertThat(adminFields.at("/slots/items/$ref").asString()).isEqualTo("#/components/schemas/Slot");
        assertThat(adminFields.at("/nearest/$ref").asString()).isEqualTo("#/components/schemas/Start");
        JsonNode moveFields = schemas.path("MoveAvailability").path("properties");
        assertThat(moveFields.propertyNames()).containsExactlyInAnyOrder(
                "timeZone", "intervalMinutes", "durationMinutes", "bufferMinutes", "version", "starts", "nearest");
        assertSalonLocalDateTime(moveFields.at("/starts/items"));
        assertSalonLocalDateTime(moveFields.at("/nearest"));
        assertThat(moveFields.at("/version/format").asString()).isEqualTo("int64");
    }

    private static void assertSalonLocalDateTime(JsonNode schema) {
        assertThat(schema.has("format")).isFalse();
        assertThat(schema.path("pattern").asString()).isEqualTo(SALON_LOCAL_DATE_TIME_PATTERN);
    }

    private static String responseReference(JsonNode paths, String endpoint) {
        return paths.path(endpoint).at("/get/responses/200/content").path("application/json")
                .at("/schema/$ref").asString();
    }

    @Test
    void previewsKeepJsonFieldsAndExplicitNullsWithoutNearestSearch(@Autowired ObjectMapper json) throws Exception {
        JsonNode adminPreview = json.readTree(mvc.perform(get(PATH + "/availability")
                        .param("date", monday.toString()).with(admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        String path = booked("09:05", registered());
        JsonNode movePreview = json.readTree(mvc.perform(get(path + "/availability")
                        .param("date", monday.toString()).with(admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(adminPreview.propertyNames()).containsExactlyInAnyOrder(
                "offerId", "date", "timeZone", "intervalMinutes", "closed", "slots", "nearest");
        assertThat(adminPreview.path("offerId").isNull()).isTrue();
        assertThat(adminPreview.path("nearest").isNull()).isTrue();
        assertThat(adminPreview.at("/slots/0/time").asString()).isEqualTo("09:00");
        assertThat(movePreview.propertyNames()).containsExactlyInAnyOrder(
                "timeZone", "intervalMinutes", "durationMinutes", "bufferMinutes", "version", "starts", "nearest");
        assertThat(movePreview.path("nearest").isNull()).isTrue();
        assertThat(movePreview.at("/starts/0").asString()).isEqualTo(monday + "T09:00:00");
    }

    @Test
    void restrictedMovePreviewStopsAfterTheDetailsRead(@Autowired TransactionTemplate transactions) throws Exception {
        String path = booked("09:05", registered());
        jdbc.update("UPDATE payment SET payment_method='KARTA_ONLINE', payment_status='ZWROCONA' WHERE id_order=?",
                units().getFirst().orderId());
        transactions.executeWithoutResult(tx -> {
            long before = selectCount();
            assertDoesNotThrow(() -> mvc.perform(get(path + "/availability").param("date", monday.toString())
                            .with(admin()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAYMENT_NOT_ELIGIBLE")));
            assertThat(selectCount() - before).isEqualTo(1);
            // The expected conflict also marks this enclosing measurement transaction for rollback.
            tx.setRollbackOnly();
        });
    }

    @Test
    void adminPreviewAndNearestSearchStopAtTheLastBookableDay() throws Exception {
        mvc.perform(get(PATH + "/availability").param("date", LAST_DAY.toString()).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intervalMinutes").value(5));
        mvc.perform(get(PATH + "/availability").param("date", "2028-01-01").with(admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        mvc.perform(get(PATH + "/availability").param("date", LAST_DAY.toString())
                        .param("offerId", Long.toString(offerId)).param("includeNext", "true").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nearest.date").value(LAST_DAY.toString()));

        String path = booked("10:05", registered());
        mvc.perform(get(path + "/availability").with(admin()).param("from", LAST_DAY.toString())
                        .param("to", "2028-01-01").param("includeNext", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nearest").value("2027-12-31T09:00:00"))
                .andExpect(jsonPath("$.starts", hasItem("2027-12-31T19:15:00")));
        mvc.perform(get(path + "/availability").with(admin()).param("from", LAST_DAY.toString())
                        .param("to", "2028-01-02"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        for (String date : List.of("2028-01-01", "9999-12-31")) {
            mvc.perform(get(path + "/availability").with(admin()).param("date", date))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        }

        // Another appointment must block the last day, since the moved order's own units are reusable.
        booked("11:00", GUEST);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_guest_order)
                WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+5 FROM n WHERE i < 655)
                SELECT TIMESTAMPADD(MINUTE,i,'2027-12-31 09:00'),id_guest_order FROM n CROSS JOIN guest_order
                """);
        mvc.perform(get(PATH + "/availability").param("date", LAST_DAY.toString())
                        .param("offerId", Long.toString(offerId)).param("includeNext", "true").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nearest").isEmpty());
        mvc.perform(get(path + "/availability").with(admin()).param("date", LAST_DAY.toString())
                        .param("includeNext", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.starts").isEmpty())
                .andExpect(jsonPath("$.nearest").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void adminCreationEditsAndMovesRespectTheSameInclusiveBoundary(boolean guest) throws Exception {
        String customer = guest ? GUEST : registered();
        String invalid = payload(LAST_DAY.plusDays(1), "12:05", customer, true);
        mvc.perform(create("outside", invalid).with(admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)
                     + (SELECT COUNT(*) FROM payment) + (SELECT COUNT(*) FROM appointment_slot)
                """, Long.class)).isZero();
        // Admin keys are registered in a separate transaction, even for an unsuccessful attempt.
        mvc.perform(create("outside", payload("12:05", customer, false)).with(admin()))
                .andExpect(status().isConflict());
        verifyNoInteractions(email);

        String location = mvc.perform(create("last-day", payload(LAST_DAY, "09:05", customer, false)).with(admin()))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String movePath = location.replace("/calendar/", "/") + "/reschedule";
        List<Unit> original = units();
        long id = guest ? original.getFirst().guestId() : original.getFirst().orderId();
        String editPath = guest ? "/guestorders/{id}" : "/orders/{id}";
        String edit = guest ? """
                {"firstname":"Alicja","lastname":"Kowal","phonenumber":"500600700",
                 "idOffer":%d,"visitDate":"2028-01-01T12:15:00","expectedVersion":0}
                """ : """
                {"idOffer":%d,"visitDate":"2028-01-01T12:15:00","expectedVersion":0}
                """;
        mvc.perform(put(editPath, id).with(admin()).contentType(MediaType.APPLICATION_JSON).content(edit.formatted(offerId)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        mvc.perform(post(movePath).with(admin()).header("Idempotency-Key", "outside-move")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"newStart":"2028-01-01T12:05:00","expectedVersion":0,"sendNotification":true}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        assertThat(units()).isEqualTo(original);
        mvc.perform(get(location).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.start").value("2027-12-31T09:05:00"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));
        assertThat(jdbc.queryForObject("SELECT amount FROM payment", java.math.BigDecimal.class))
                .isEqualByComparingTo("25.50");
        verifyNoInteractions(email);

        mvc.perform(move(movePath, "move-back", "12:05", 0).with(admin())).andExpect(status().isOk());
        mvc.perform(put(editPath, id).with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content(edit.formatted(offerId).replace("2028-01-01", "2027-12-31")
                                .replace("\"expectedVersion\":0", "\"expectedVersion\":1")))
                .andExpect(status().isOk());
        assertThat(units()).hasSize(9);
        assertThat(units().getFirst().start()).isEqualTo(LAST_DAY.atTime(12, 15));
    }

    @Test
    void legacyVisitBeyondTheHorizonCanBeReadEditedWithoutMovingAndCancelled() throws Exception {
        booked("10:05", GUEST);
        long id = units().getFirst().guestId();
        jdbc.update("UPDATE guest_order SET visit_date='2028-01-03 10:05' WHERE id_guest_order=?", id);
        jdbc.update("UPDATE appointment_slot SET visit_date=TIMESTAMP('2028-01-03',TIME(visit_date)) WHERE id_guest_order=?", id);
        List<Unit> legacyUnits = units();
        String details = PATH + "/calendar/guest-order/" + id;
        mvc.perform(get(PATH + "/calendar").with(admin()).param("from", "2028-01-03").param("to", "2028-01-04"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.appointments[0].id").value("guest-order:" + id));
        mvc.perform(get(details).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.start").value("2028-01-03T10:05:00"));

        String edit = """
                {"firstname":"Anna","lastname":"Kowal","phonenumber":"500600700","idOffer":%d,
                 "visitDate":"2028-01-03T10:05:00","expectedVersion":0}
                """.formatted(offerId);
        mvc.perform(put("/guestorders/{id}", id).with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content(edit.replace("10:05", "10:10")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(HORIZON_MESSAGE));
        mvc.perform(put("/guestorders/{id}", id).with(admin()).contentType(MediaType.APPLICATION_JSON).content(edit))
                .andExpect(status().isOk());
        assertThat(units()).isEqualTo(legacyUnits);
        mvc.perform(get(details).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.firstName").value("Anna")).andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/admin/guest-orders/{id}/cancel", id).param("expectedVersion", "1").with(admin()))
                .andExpect(status().isOk());
        assertThat(units()).isEmpty();
        mvc.perform(get(details).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.appointmentStatus").value("ANULOWANE"));
    }

    @Test
    void fiveMinutePreviewWithoutAnOfferDoesNotPromiseRoomForTheWholeService() throws Exception {
        mvc.perform(get(PATH + "/availability").param("date", monday.toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[131].time").value("19:55"))
                .andExpect(jsonPath("$.slots[131].available").value(true));
        mvc.perform(get(PATH + "/availability").param("date", monday.toString())
                        .param("offerId", Long.toString(offerId)).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[123].time").value("19:15"))
                .andExpect(jsonPath("$.slots[123].available").value(true))
                .andExpect(jsonPath("$.slots[124].time").value("19:20"))
                .andExpect(jsonPath("$.slots[124].available").value(false))
                .andExpect(jsonPath("$.slots[131].available").value(false));

        mvc.perform(create("buffer-overrun", payload("19:20", GUEST, false)).with(admin()))
                .andExpect(status().isBadRequest());
        assertThat(units()).isEmpty();
        mvc.perform(create("exact-close", payload("19:15", GUEST, false)).with(admin()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.blockedUntil").value(monday + "T20:00:00"));
        assertThat(units()).hasSize(9);
    }

    @Test
    void moveAndCancellationKeepTheOtherOwnersUnitsEvenWhenNumericIdsMatch() throws Exception {
        String path = booked("09:05", registered());
        booked("10:00", GUEST);
        List<Unit> before = units();
        assertThat(before).hasSize(18);
        long id = before.getFirst().orderId();
        List<Unit> guestUnits = before.subList(9, 18);
        assertThat(guestUnits).allMatch(unit -> unit.orderId() == null && unit.guestId() == id);
        assertPublicStart("09:15", false);

        mvc.perform(get(path + "/availability").param("date", monday.toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.starts", not(hasItem(monday + "T09:05:00"))))
                .andExpect(jsonPath("$.starts", hasItem(monday + "T09:15:00")))
                .andExpect(jsonPath("$.starts", not(hasItem(monday + "T09:20:00"))));
        mvc.perform(move(path, "buffer-only", "09:20", 0).with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
        assertThat(units()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT version FROM user_order", Long.class)).isZero();

        mvc.perform(move(path, "adjacent", "09:15", 0).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.blockedUntil").value(monday + "T10:00:00"))
                .andExpect(jsonPath("$.version").value(1));
        List<Unit> after = units();
        assertThat(after).hasSize(18);
        assertThat(after.subList(0, 7)).isEqualTo(before.subList(2, 9));
        assertThat(after.subList(9, 18)).isEqualTo(guestUnits);
        for (int i = 0; i < 9; i++) {
            Unit unit = after.get(i);
            assertThat(unit.orderId()).isEqualTo(id);
            assertThat(unit.guestId()).isNull();
            assertThat(unit.start()).isEqualTo(monday.atTime(9, 15).plusMinutes(5L * i));
        }
        assertThat(jdbc.queryForObject("SELECT visit_date FROM user_order", LocalDateTime.class))
                .isEqualTo(monday.atTime(9, 15));
        mvc.perform(post("/admin/orders/{id}/cancel", id).param("expectedVersion", "1").with(admin()))
                .andExpect(status().isOk());
        assertThat(units()).isEqualTo(guestUnits);
        assertPublicStart("09:15", true);
        assertPublicStart("09:30", false);
        mvc.perform(get(PATH + "/calendar/order/{id}", id).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.appointmentStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.canReschedule").value(false));
    }

    @ParameterizedTest
    @CsvSource({"true, -15", "false, -5", "true, 5", "false, 15"})
    void overlappingMoveKeepsSharedRowsAndTheOtherOrderWithTheSameId(boolean guest, int shiftMinutes)
            throws Exception {
        String path = booked("10:00", guest ? GUEST : registered());
        booked("11:00", guest ? registered() : GUEST);
        List<Unit> before = units();
        Unit owner = before.getFirst();
        assertThat(guest ? owner.guestId() : owner.orderId())
                .isNotNull().isEqualTo(guest ? before.getLast().orderId() : before.getLast().guestId());
        LocalDateTime target = monday.atTime(10, 0).plusMinutes(shiftMinutes);
        List<Unit> shared = before.stream()
                .filter(unit -> !unit.start().isBefore(target) && unit.start().isBefore(target.plusMinutes(45)))
                .toList();
        assertThat(shared).hasSize(9 - Math.abs(shiftMinutes) / 5);

        mvc.perform(get(path + "/availability").param("date", monday.toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.starts", hasItem(target + ":00")))
                .andExpect(jsonPath("$.starts", not(hasItem(monday + "T10:20:00"))));
        mvc.perform(move(path, "overlap", target.toLocalTime().toString(), 0).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));

        List<Unit> after = units();
        assertThat(after).hasSize(18).containsAll(shared);
        assertThat(after.subList(9, 18)).isEqualTo(before.subList(9, 18));
        for (int i = 0; i < 9; i++) {
            Unit unit = after.get(i);
            assertThat(unit.start()).isEqualTo(target.plusMinutes(5L * i));
            assertThat(unit.orderId()).isEqualTo(owner.orderId());
            assertThat(unit.guestId()).isEqualTo(owner.guestId());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void completingWithTheSameOfferKeepsAllBookedValues(boolean guest, @Autowired ObjectMapper json)
            throws Exception {
        booked("09:05", guest ? GUEST : registered());
        List<Unit> original = units();
        jdbc.update("""
                UPDATE offer SET kind='Repriced', cost=79, duration_minutes=55, buffer_minutes=15
                WHERE id_offer=?
                """, offerId);

        mvc.perform(offerEdit(original.getFirst(), offerId, "ZREALIZOWANE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.idOffer").value(offerId))
                .andExpect(jsonPath("$.offer.kind").value("dreadlocks"))
                .andExpect(jsonPath("$.offer.cost").value(25.50))
                .andExpect(jsonPath("$.offer.durationMinutes").value(35))
                .andExpect(jsonPath("$.offer.bufferMinutes").value(10))
                .andExpect(jsonPath("$.orderStatus").value("ZREALIZOWANE"))
                .andExpect(jsonPath("$.version").value(1));

        assertThat(units()).isEqualTo(original);
        assertPaymentAmount("25.50");
        ActionType action = guest ? ActionType.GUEST_ORDER_UPDATED : ActionType.ORDER_UPDATED;
        assertThat(applicationEvents.stream(AuditEvent.class).filter(event -> event.action() == action))
                .singleElement().satisfies(event -> {
                    JsonNode details = json.readTree(event.detailsJson());
                    assertThat(details.path("oldOrderStatus").asString()).isEqualTo("NOWE");
                    assertThat(details.path("newStatus").asString()).isEqualTo("ZREALIZOWANE");
                    assertThat(details.path("visitDate").asString()).isEqualTo(monday + "T09:05");
                });
    }

    @Test
    void editingGuestContactKeepsTheBookedServiceAndPayment() throws Exception {
        booked("09:05", GUEST);
        List<Unit> original = units();
        jdbc.update("UPDATE offer SET cost=80, duration_minutes=60 WHERE id_offer=?", offerId);

        mvc.perform(put("/guestorders/{id}", original.getFirst().guestId()).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"firstname":"Anna","lastname":"Kowal","phonenumber":"500600700",
                                 "idOffer":%d,"visitDate":"%sT09:05:00","expectedVersion":0}
                                """.formatted(offerId, monday)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstname").value("Anna"))
                .andExpect(jsonPath("$.offer.cost").value(25.50))
                .andExpect(jsonPath("$.offer.durationMinutes").value(35))
                .andExpect(jsonPath("$.version").value(1));

        assertThat(units()).isEqualTo(original);
        assertPaymentAmount("25.50");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyAnOrderWithoutACatalogueLinkCanOmitTheOfferId(boolean guest) throws Exception {
        booked("09:05", guest ? GUEST : registered());
        List<Unit> original = units();

        mvc.perform(offerEdit(original.getFirst(), null, "ZREALIZOWANE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Offer ID is required"));

        jdbc.update("DELETE FROM offer WHERE id_offer=?", offerId);
        mvc.perform(offerEdit(original.getFirst(), offerId, "ZREALIZOWANE")).andExpect(status().isNotFound());
        mvc.perform(offerEdit(original.getFirst(), null, "ZREALIZOWANE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.idOffer").value(nullValue()))
                .andExpect(jsonPath("$.offer.kind").value("dreadlocks"))
                .andExpect(jsonPath("$.offer.cost").value(25.50))
                .andExpect(jsonPath("$.offer.durationMinutes").value(35))
                .andExpect(jsonPath("$.offer.bufferMinutes").value(10))
                .andExpect(jsonPath("$.version").value(1));

        assertPaymentAmount("25.50");
        assertThat(units()).isEqualTo(original);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anotherOfferWithIdenticalBookedValuesStillChangesTheOrder(boolean guest) throws Exception {
        booked("09:05", guest ? GUEST : registered());
        List<Unit> original = units();
        jdbc.update("UPDATE offer SET kind='Retired' WHERE id_offer=?", offerId);
        long replacementId = addOffer("dreadlocks", "25.50", 35, 10);

        mvc.perform(offerEdit(original.getFirst(), replacementId, "NOWE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.idOffer").value(replacementId))
                .andExpect(jsonPath("$.version").value(1));

        assertThat(units()).isEqualTo(original);
        assertPaymentAmount("25.50");
    }

    @ParameterizedTest
    @CsvSource({"false, OPLACONA", "true, OPLACONA", "false, ZWROCONA", "true, ZWROCONA",
            "false, OCZEKUJE_NA_PLATNOSC", "true, OCZEKUJE_NA_PLATNOSC"})
    void restrictedPaymentAllowsKeepingButRejectsReplacingTheOffer(boolean guest, String paymentStatus)
            throws Exception {
        booked("09:05", guest ? GUEST : registered());
        List<Unit> original = units();
        long replacementId = addOffer("Short", "18.00", 20, 0);
        jdbc.update("UPDATE payment SET payment_method='KARTA_ONLINE', payment_status=?", paymentStatus);

        mvc.perform(offerEdit(original.getFirst(), replacementId, "NOWE")).andExpect(status().isConflict());
        mvc.perform(offerEdit(original.getFirst(), offerId, "NOWE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.idOffer").value(offerId))
                .andExpect(jsonPath("$.paymentStatus").value(paymentStatus))
                .andExpect(jsonPath("$.version").value(0));

        assertThat(units()).isEqualTo(original);
        assertPaymentAmount("25.50");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(30)
    void onlyTheCommittedShorterServiceChangesTheCalendar(
            boolean guest, @LocalServerPort int port, @Autowired JwtService jwt) throws Exception {
        booked("09:05", guest ? GUEST : registered());
        booked("10:00", guest ? registered() : GUEST);
        List<Unit> original = units();
        long longerId = addOffer("Long", "80.00", 60, 0);
        long shorterId = addOffer("Short", "18.00", 20, 0);

        try (var client = HttpClient.newHttpClient();
             var lines = client.send(calendarStream(port, jwt), HttpResponse.BodyHandlers.ofLines()).body()) {
            var reader = lines.iterator();
            assertThat(reader.next()).isEqualTo("event:ready");

            mvc.perform(offerEdit(original.getFirst(), longerId, "NOWE"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
            assertThat(units()).isEqualTo(original);
            assertThat(applicationEvents.stream(AuditEvent.class))
                    .noneMatch(event -> event.action() == ActionType.ORDER_UPDATED
                            || event.action() == ActionType.GUEST_ORDER_UPDATED);

            mvc.perform(offerEdit(original.getFirst(), shorterId, "NOWE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.offer.idOffer").value(shorterId))
                    .andExpect(jsonPath("$.version").value(1));

            assertThat(nextChange(reader)).contains("UPDATED", "\"version\":1", "09:50:00", "09:25:00");
        }

        List<Unit> remaining = units();
        assertThat(remaining).hasSize(13);
        assertThat(remaining.subList(0, 4)).isEqualTo(original.subList(0, 4));
        assertThat(remaining.subList(4, 13)).isEqualTo(original.subList(9, 18));
        String amountQuery = guest ? "SELECT amount FROM payment WHERE id_guest_order=?"
                : "SELECT amount FROM payment WHERE id_order=?";
        Unit owner = original.getFirst();
        long orderId = guest ? owner.guestId() : owner.orderId();
        assertThat(jdbc.queryForObject(amountQuery, BigDecimal.class, orderId)).isEqualByComparingTo("18.00");
    }

    private long addOffer(String name, String price, int durationMinutes, int bufferMinutes) {
        jdbc.update("INSERT INTO offer(kind,cost,duration_minutes,buffer_minutes) VALUES (?,?,?,?)",
                name, new BigDecimal(price), durationMinutes, bufferMinutes);
        return jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind=?", Long.class, name);
    }

    private void assertPaymentAmount(String expectedAmount) {
        assertThat(jdbc.queryForObject("SELECT amount FROM payment", BigDecimal.class))
                .isEqualByComparingTo(expectedAmount);
    }

    private MockHttpServletRequestBuilder offerEdit(Unit firstUnit, Long requestedOfferId, String orderStatus) {
        boolean guest = firstUnit.guestId() != null;
        long orderId = guest ? firstUnit.guestId() : firstUnit.orderId();
        String path = guest ? "/guestorders/{id}" : "/orders/{id}";
        String contact = guest ? "\"firstname\":\"Alicja\",\"lastname\":\"Kowal\",\"phonenumber\":\"500600700\"," : "";
        String body = """
                {%s"idOffer":%s,"visitDate":"%sT09:05:00","orderStatus":"%s","expectedVersion":0}
                """.formatted(contact, requestedOfferId, monday, orderStatus);
        return put(path, orderId).with(admin()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void editRollsBackAConflictingExtensionThenKeepsTheOriginalFiveMinuteStart(boolean guest) throws Exception {
        booked("09:05", guest ? GUEST : registered());
        booked("10:00", guest ? registered() : GUEST);
        List<Unit> original = units();
        long id = guest ? original.getFirst().guestId() : original.getFirst().orderId();
        String path = guest ? "/guestorders/{id}" : "/orders/{id}";
        String details = guest ? "/calendar/guest-order/{id}" : "/calendar/order/{id}";
        String contact = guest ? "\"firstname\":\"Alicja\",\"lastname\":\"Kowal\",\"phonenumber\":\"500600700\"," : "";
        jdbc.update("INSERT INTO offer(kind,cost,duration_minutes,buffer_minutes) VALUES ('Extended',45,50,10)");
        long replacement = jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind='Extended'", Long.class);
        String edit = """
                {%s"idOffer":%d,"visitDate":"%sT09:05:00","expectedVersion":0}
                """.formatted(contact, replacement, monday);
        mvc.perform(put(path, id).contentType(MediaType.APPLICATION_JSON).content(edit).with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
        assertThat(units()).isEqualTo(original);
        String payment = guest ? "SELECT amount FROM payment WHERE id_guest_order=?" : "SELECT amount FROM payment WHERE id_order=?";
        assertThat(jdbc.queryForObject(payment, java.math.BigDecimal.class, id)).isEqualByComparingTo("25.50");
        jdbc.update("UPDATE offer SET buffer_minutes=5 WHERE id_offer=?", replacement);
        mvc.perform(put(path, id).contentType(MediaType.APPLICATION_JSON).content(edit).with(admin()))
                .andExpect(status().isOk());
        List<Unit> edited = units();
        assertThat(edited).hasSize(20);
        assertThat(edited.subList(0, 9)).isEqualTo(original.subList(0, 9));
        assertThat(edited.subList(11, 20)).isEqualTo(original.subList(9, 18));
        assertThat(jdbc.queryForObject(payment, java.math.BigDecimal.class, id)).isEqualByComparingTo("45");
        mvc.perform(get(PATH + details, id).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.start").value(monday + "T09:05:00"))
                .andExpect(jsonPath("$.serviceName").value("Extended"))
                .andExpect(jsonPath("$.bookedPrice").value(45)).andExpect(jsonPath("$.bufferMinutes").value(5));
    }

    @Test
    void anotherAdminCannotReplayCreationOrReschedulingAfterTheVisitHasMoved() throws Exception {
        jdbc.update("UPDATE `user` SET role='ADMIN' WHERE id_user=?", customerId);
        var otherAdmin = as(customerId, "johndoe@example.com", Role.ADMIN);
        String path = booked("09:05", GUEST);
        mvc.perform(move(path, "move-owner", "11:05", 0).with(admin())).andExpect(status().isOk());
        List<Unit> moved = units();

        mvc.perform(create("booking-0905", payload("09:05", GUEST, false)).with(otherAdmin))
                .andExpect(status().isConflict());
        mvc.perform(move(path, "move-owner", "11:05", 0).with(otherAdmin)).andExpect(status().isConflict());
        assertThat(units()).isEqualTo(moved);
        assertThat(jdbc.queryForObject("SELECT version FROM guest_order", Long.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Long.class)).isOne();
    }

    @Test
    @Timeout(45)
    void concurrentMoveAndCancellationCommitOnlyOneVersion(@LocalServerPort int port, @Autowired JwtService jwt)
            throws Exception {
        String path = booked("09:05", GUEST);
        long id = units().getFirst().guestId();
        var start = new CountDownLatch(1);
        try (var client = HttpClient.newHttpClient();
             var lines = client.send(calendarStream(port, jwt), HttpResponse.BodyHandlers.ofLines()).body();
             var workers = Executors.newFixedThreadPool(2)) {
            var reader = lines.iterator();
            assertThat(reader.next()).isEqualTo("event:ready");
            var movement = workers.submit(() -> {
                start.await();
                return mvc.perform(move(path, "move-first", "12:05", 0).with(admin())).andReturn().getResponse().getStatus();
            });
            var cancellation = workers.submit(() -> {
                start.await();
                return mvc.perform(post("/admin/guest-orders/{id}/cancel", id)
                        .param("expectedVersion", "0").with(admin())).andReturn().getResponse().getStatus();
            });
            start.countDown();
            int moveStatus = movement.get(20, TimeUnit.SECONDS);
            int cancelStatus = cancellation.get(20, TimeUnit.SECONDS);
            assertThat(List.of(moveStatus, cancelStatus)).containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForObject("SELECT version FROM guest_order", Long.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT payment_status FROM payment", String.class)).isEqualTo("NIE_WYMAGANA");
            if (moveStatus == 200) {
                assertThat(jdbc.queryForObject("SELECT order_status FROM guest_order", String.class)).isEqualTo("NOWE");
                List<Unit> moved = units();
                assertThat(moved).hasSize(9).allMatch(unit -> unit.guestId() == id);
                assertThat(moved.getFirst().start()).isEqualTo(monday.atTime(12, 5));
            } else {
                assertThat(jdbc.queryForObject("SELECT order_status FROM guest_order", String.class)).isEqualTo("ANULOWANE");
                assertThat(units()).isEmpty();
            }
            // A subsequent creation delimits the stream without a sleep or a negative timeout assertion.
            booked("15:00", registered());
            assertThat(nextChange(reader)).contains("guest-order:" + id, "\"version\":1",
                    moveStatus == 200 ? "RESCHEDULED" : "CANCELLED");
            assertThat(nextChange(reader)).contains("CREATED", "15:00:00");
        }
    }

    /** SQL deliberately places one of the guest's own units outside the original snapshot. */
    @Test
    void guestCanReuseAnOwnedUnitOnAnotherDayAndReleaseTheOldInterval() throws Exception {
        String path = booked("09:05", GUEST);
        long guestOrderId = units().getFirst().guestId();
        LocalDate targetDate = monday.plusWeeks(1);
        jdbc.update("INSERT INTO appointment_slot(visit_date,id_guest_order) VALUES (?,?)",
                targetDate.atTime(9, 25), guestOrderId);
        Unit shared = units().getLast();

        mvc.perform(get(path + "/availability").param("date", targetDate.toString()).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.starts", hasItem(targetDate + "T09:15:00")));
        mvc.perform(post(path).with(admin()).header("Idempotency-Key", "another-day")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"newStart":"%sT09:15:00","expectedVersion":0,"sendNotification":false}
                                """.formatted(targetDate)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));

        assertThat(units()).hasSize(9).contains(shared)
                .allMatch(unit -> unit.guestId() == guestOrderId && unit.start().toLocalDate().equals(targetDate));
        assertPublicStart("09:15", true);
    }

    @Test
    void adminSearchFromClosedSundayReadsOfferAndOccupancyOnce(@Autowired TransactionTemplate transactions) {
        LocalDate sunday = monday.minusDays(1);

        transactions.executeWithoutResult(transaction -> {
            long before = selectCount();

            assertDoesNotThrow(() -> mvc.perform(get(PATH + "/availability").with(admin())
                            .param("date", sunday.toString())
                            .param("offerId", Long.toString(offerId))
                            .param("includeNext", "true"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.closed").value(true))
                    .andExpect(jsonPath("$.slots").isEmpty())
                    .andExpect(jsonPath("$.nearest.date").value(monday.toString()))
                    .andExpect(jsonPath("$.nearest.time").value("09:00")));

            assertThat(selectCount() - before).isEqualTo(2);
        });
    }

    @Test
    void movePreviewReadsDetailsAndOccupiedStartsOnce(@Autowired TransactionTemplate transactions) throws Exception {
        String path = booked("09:05", registered());
        booked("11:00", GUEST);
        // Use one MySQL session to count both the JDBC details query and the JPA range query.
        transactions.executeWithoutResult(transaction -> {
            long before = selectCount();
            assertDoesNotThrow(() -> mvc.perform(get(path + "/availability").param("date", monday.toString())
                            .param("includeNext", "true").with(admin()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.starts", hasItem(monday + "T09:15:00")))
                    .andExpect(jsonPath("$.nearest").value(monday + "T09:00:00")));
            assertThat(selectCount() - before).isEqualTo(2);
        });
    }

    private long selectCount() {
        return jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_select'", (rs, row) -> rs.getLong(2));
    }

    /** R01. SQL deliberately injects a foreign unit inside the snapshot, outside normal booking invariants. */
    @Test
    @Timeout(30)
    void foreignUnitInsideACorruptSnapshotCannotBeTakenByAMove(@LocalServerPort int port, @Autowired JwtService jwt)
            throws Exception {
        String path = booked("09:05", registered());
        booked("11:00", GUEST);
        long guestId = units().getLast().guestId();
        assertThat(jdbc.update("UPDATE appointment_slot SET id_order=NULL,id_guest_order=? WHERE visit_date=?",
                guestId, monday.atTime(9, 25))).isOne();
        List<Unit> before = units();

        assertThat(before).filteredOn(unit -> unit.start().equals(monday.atTime(9, 25)))
                .singleElement().extracting(Unit::guestId).isEqualTo(guestId);
        try (var client = HttpClient.newHttpClient();
             var lines = client.send(calendarStream(port, jwt), HttpResponse.BodyHandlers.ofLines()).body()) {
            var reader = lines.iterator();
            assertThat(reader.next()).isEqualTo("event:ready");
            var preview = mvc.perform(get(path + "/availability").param("date", monday.toString())
                            .param("includeNext", "true").with(admin()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.starts").isArray());
            mvc.perform(move(path, "corrupt-owner", "09:15", 0).with(admin()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
            assertThat(units()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT version FROM user_order", Long.class)).isZero();
            // The first event must come from the next committed booking, never from the failed move.
            booked("15:00", GUEST);
            assertThat(nextChange(reader)).contains("CREATED", "15:00:00");
            preview.andExpect(jsonPath("$.starts", not(hasItem(monday + "T09:15:00"))))
                    .andExpect(jsonPath("$.starts", hasItem(monday + "T09:30:00")))
                    .andExpect(jsonPath("$.nearest").value(monday + "T09:30:00"));
        }
    }

    private record Unit(long id, LocalDateTime start, Long orderId, Long guestId) {}

    private List<Unit> units() {
        return jdbc.query("""
                SELECT id_appointment_slot, visit_date, id_order, id_guest_order
                FROM appointment_slot ORDER BY visit_date
                """, (rs, row) -> new Unit(rs.getLong(1), rs.getObject(2, LocalDateTime.class),
                rs.getObject(3, Long.class), rs.getObject(4, Long.class)));
    }

    private void assertPublicStart(String time, boolean available) throws Exception {
        mvc.perform(get("/appointments/availability").param("date", monday.toString())
                        .param("offerId", Long.toString(offerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[?(@.time == '" + time + "')].available",
                        org.hamcrest.Matchers.contains(available)));
    }

    @Test
    void simultaneousMovesOnlyCommitOnce() throws Exception {
        String path = booked("09:05", GUEST);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = java.util.stream.Stream.of("10:05", "11:05").map(time -> workers.submit(() -> {
                start.await();
                return mvc.perform(move(path, "race-" + time.replace(":", ""), time, 0).with(admin()))
                        .andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            assertThat(new int[]{results.getFirst().get(20, TimeUnit.SECONDS), results.getLast().get(20, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "KARTA_NA_MIEJSCU,NIE_WYMAGANA,200", "KARTA_ONLINE,OPLACONA,200", "BLIK_ONLINE,OPLACONA,200",
            "BLIK_ONLINE,OCZEKUJE_NA_PLATNOSC,409", "KARTA_ONLINE,ZWROCONA,409", "KARTA_ONLINE,WYGASLA,409"
    })
    void moveChecksPaymentWithoutChangingIt(String method, String status, int expected) throws Exception {
        String path = booked("09:05", registered());
        jdbc.update("UPDATE payment SET payment_method=?, payment_status=?", method, status);
        var before = jdbc.queryForMap("SELECT * FROM payment");
        mvc.perform(move(path, "payment", "09:10", 0).content("""
                {"newStart":"%sT09:10:00","expectedVersion":0,"sendNotification":false}
                """.formatted(monday)).with(admin())).andExpect(status().is(expected));
        assertThat(jdbc.queryForMap("SELECT * FROM payment")).isEqualTo(before);
        verifyNoInteractions(email);
    }

    @Test
    void retriesMysqlDeadlockWithoutCommittingPartialChanges() throws Exception {
        String path = booked("09:05", registered());
        // Fail after the slots, version and replay result have all been written, before commit.
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var bus = context.getBean("applicationEventMulticaster",
                org.springframework.context.event.ApplicationEventMulticaster.class);
        org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> listener =
                event -> {
                    if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                            && payload.getPayload() instanceof pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent
                            && attempts.incrementAndGet() == 1) {
                        throw new org.springframework.dao.CannotAcquireLockException("Simulated deadlock victim",
                                new java.sql.SQLException("Victim", "40001", 1213));
                    }
                };
        bus.addApplicationListener(listener);
        try {
            for (int i = 0; i < 2; i++) {
                mvc.perform(move(path, "retry", "09:10", 0).with(admin())).andExpect(status().isOk());
            }
            assertThat(attempts).hasValue(2);
            assertThat(jdbc.queryForObject("SELECT version FROM user_order", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(9);
            verify(email, after(500).times(1)).sendHtmlEmail(eq("johndoe@example.com"),
                    eq("Zmiana terminu wizyty"), anyString(), anyString());
        } finally {
            bus.removeApplicationListener(listener);
        }
    }

    @Test
    void movingAnUnlistedServiceExcludesCurrentStartAndRejectsStaleCancellation() throws Exception {
        String path = booked("09:00", GUEST);
        jdbc.update("UPDATE guest_order SET id_offer=NULL");
        long id = jdbc.queryForObject("SELECT id_guest_order FROM guest_order", Long.class);
        mvc.perform(get(path + "/availability").param("date", monday.toString()).param("includeNext","true").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nearest").value(monday + "T09:05:00"));
        mvc.perform(move(path, "missing-offer", "09:05", 0).with(admin())).andExpect(status().isOk());
        mvc.perform(post("/admin/guest-orders/{id}/cancel", id).param("expectedVersion", "0").with(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_STALE"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/guestorders/{id}", id)
                        .with(admin()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"firstname":"Alicja","lastname":"Kowal","phonenumber":"500600700","expectedVersion":0,
                         "visitDate":"%sT09:10:00","orderStatus":"NOWE"}
                        """.formatted(monday)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_STALE"));
        assertThat(jdbc.queryForObject("SELECT MIN(visit_date) FROM appointment_slot", java.time.LocalDateTime.class))
                .isEqualTo(monday.atTime(9,5));
    }

    private long userId(String address) {
        return jdbc.queryForObject("SELECT id_user FROM user WHERE email = ?", Long.class, address);
    }

    private String registered() {
        return "{\"type\":\"REGISTERED\",\"userId\":" + customerId + "}";
    }

    private String payload(String time, String customer, boolean confirmation) {
        return payload(monday, time, customer, confirmation);
    }

    private String payload(LocalDate date, String time, String customer, boolean confirmation) {
        return """
                {"offerId":%d,"start":"%sT%s:00","sendConfirmation":%b,"customer":%s}
                """.formatted(offerId, date, time, confirmation, customer);
    }

    private MockHttpServletRequestBuilder create(String idempotencyKey, String body) {
        return post(PATH).header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private RequestPostProcessor admin() {
        return as(adminId, "admin@test.com", Role.ADMIN);
    }

    private RequestPostProcessor customer() {
        return as(customerId, "johndoe@example.com", Role.USER);
    }

    private RequestPostProcessor as(long id, String address, Role role) {
        var principal = new UserPrincipal(id, address, "", role);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }
}
