package pl.barbershopproject.barbershop.integration.appointment;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.appointment.AppointmentSlotRepository;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.Month;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUserPrincipal;

class BookingConflictIntegrationTest extends BaseIntegrationTest {

    private static final LocalDateTime FUTURE_VISIT_DATE =
            LocalDateTime.of(2026, Month.DECEMBER, 15, 10, 0);

    private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    private static final String AVAILABILITY = "/appointments/availability?offerId={id}&date={date}";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OfferRepository offerRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private GuestOrderRepository guestOrderRepository;
    @Autowired
    private AppointmentSlotRepository appointmentSlotRepository;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        cleanBookingData();
    }

    @AfterEach
    void tearDown() {
        cleanBookingData();
    }

    @DisplayName("Should reject guest order when guest order already reserved the same visit date")
    @Test
    void shouldRejectGuestOrder_WhenGuestOrderAlreadyReservedSameVisitDate() throws Exception {
        // given
        LocalDateTime visitDate = futureVisitDate();
        Long offerId = firstOfferId();

        ObjectNode firstGuestOrder = createGuestOrderRequest(
                "GuestJohn",
                "GuestDoe",
                "guestjohn@example.com",
                offerId,
                visitDate
        );

        ObjectNode secondGuestOrder = createGuestOrderRequest(
                "GuestJane",
                "GuestSmith",
                "guestjane@example.com",
                offerId,
                visitDate
        );

        // when, then
        mockMvc.perform(post("/guestorders")
                        .header("Idempotency-Key", idempotencyKey("guest-guest-first"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstGuestOrder)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.guestOrderId").exists())
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        mockMvc.perform(post("/guestorders")
                        .header("Idempotency-Key", idempotencyKey("guest-guest-second"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(secondGuestOrder)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"))
                .andExpect(jsonPath("$.message").value("Termin " + visitDate + " jest już zajęty"))
                .andExpect(jsonPath("$.status").value("CONFLICT"));

        assertEquals(1, guestOrderRepository.count());
        assertEquals(0, orderRepository.count());
        assertEquals(6, appointmentSlotRepository.count());
    }

    @DisplayName("Should reject user order when guest order already reserved the same visit date")
    @Test
    void shouldRejectUserOrder_WhenGuestOrderAlreadyReservedSameVisitDate() throws Exception {
        // given
        LocalDateTime visitDate = futureVisitDate();
        Long offerId = firstOfferId();
        String token = createJwtTokenForUser("johndoe@example.com");

        ObjectNode guestOrder = createGuestOrderRequest(
                "GuestJohn",
                "GuestDoe",
                "guestjohn@example.com",
                offerId,
                visitDate
        );

        ObjectNode userOrder = createUserOrderRequest(offerId, visitDate);

        // when, then
        mockMvc.perform(post("/guestorders")
                        .header("Idempotency-Key", idempotencyKey("guest-user-guest"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(guestOrder)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.guestOrderId").exists())
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        mockMvc.perform(post("/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey("guest-user-user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(userOrder)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"))
                .andExpect(jsonPath("$.message").value("Termin " + visitDate + " jest już zajęty"))
                .andExpect(jsonPath("$.status").value("CONFLICT"));

        assertEquals(1, guestOrderRepository.count());
        assertEquals(0, orderRepository.count());
        assertEquals(6, appointmentSlotRepository.count());
    }

    @DisplayName("Should reject guest order when user order already reserved the same visit date")
    @Test
    void shouldRejectGuestOrder_WhenUserOrderAlreadyReservedSameVisitDate() throws Exception {
        // given
        LocalDateTime visitDate = futureVisitDate();
        Long offerId = firstOfferId();
        String token = createJwtTokenForUser("johndoe@example.com");

        ObjectNode userOrder = createUserOrderRequest(offerId, visitDate);

        ObjectNode guestOrder = createGuestOrderRequest(
                "GuestJohn",
                "GuestDoe",
                "guestjohn@example.com",
                offerId,
                visitDate
        );

        // when, then
        mockMvc.perform(post("/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey("user-guest-user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(userOrder)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").exists())
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        mockMvc.perform(post("/guestorders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", idempotencyKey("user-guest-guest"))
                        .content(objectMapper.writeValueAsString(guestOrder)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"))
                .andExpect(jsonPath("$.message").value("Termin " + visitDate + " jest już zajęty"))
                .andExpect(jsonPath("$.status").value("CONFLICT"));

        assertEquals(0, guestOrderRepository.count());
        assertEquals(1, orderRepository.count());
        assertEquals(6, appointmentSlotRepository.count());
    }

    @DisplayName("Should reject second user order when user order already reserved the same visit date")
    @Test
    void shouldRejectUserOrder_WhenUserOrderAlreadyReservedSameVisitDate() throws Exception {
        // given
        LocalDateTime visitDate = futureVisitDate();
        Long offerId = firstOfferId();
        String token = createJwtTokenForUser("johndoe@example.com");

        ObjectNode firstUserOrder = createUserOrderRequest(offerId, visitDate);
        ObjectNode secondUserOrder = createUserOrderRequest(offerId, visitDate);

        // when, then
        mockMvc.perform(post("/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey("user-user-first"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstUserOrder)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").exists())
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        mockMvc.perform(post("/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey("user-user-second"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(secondUserOrder)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"))
                .andExpect(jsonPath("$.message").value("Termin " + visitDate + " jest już zajęty"))
                .andExpect(jsonPath("$.status").value("CONFLICT"));

        assertEquals(0, guestOrderRepository.count());
        assertEquals(1, orderRepository.count());
        assertEquals(6, appointmentSlotRepository.count());
    }

    private ObjectNode createUserOrderRequest(Long offerId, LocalDateTime visitDate) {
        return objectMapper.createObjectNode()
                .put("idOffer", offerId)
                .put("visitDate", visitDate.toString())
                .put("paymentMethod", "GOTOWKA");
    }

    private ObjectNode createGuestOrderRequest(
            String firstname,
            String lastname,
            String email,
            Long offerId,
            LocalDateTime visitDate
    ) {
        return objectMapper.createObjectNode()
                .put("firstname", firstname)
                .put("lastname", lastname)
                .put("phonenumber", "123456789")
                .put("email", email)
                .put("idOffer", offerId)
                .put("visitDate", visitDate.toString())
                .put("paymentMethod", "GOTOWKA");
    }

    private String createJwtTokenForUser(String email) {
        var user = userRepository.findByEmail(email)
                .orElseThrow();

        return jwtService.generateAccessToken(
                createUserPrincipal(user)
        );
    }

    private Long firstOfferId() {
        Offer offer = offerRepository.findAll()
                .stream()
                .findFirst()
                .orElseThrow();

        return offer.getIdOffer();
    }

    private LocalDateTime futureVisitDate() {
        return FUTURE_VISIT_DATE;
    }

    private void cleanBookingData() {
        guestOrderRepository.deleteAll();
        orderRepository.deleteAll();
        appointmentSlotRepository.deleteAll();
    }

    private String idempotencyKey(String suffix) {
        return "booking-conflict-" + suffix;
    }
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,false"})
    void simultaneousOverlappingReservationsHaveOneWinner(boolean registeredA, boolean registeredB) throws Exception {
        long offerId = firstOfferId();
        String token = createJwtTokenForUser("johndoe@example.com");
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> submitConcurrent(barrier, token, offerId, registeredA, 0));
            var b = workers.submit(() -> submitConcurrent(barrier, token, offerId, registeredB, 15));
            assertThat(java.util.List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertEquals(1, guestOrderRepository.count() + orderRepository.count());
        assertEquals(6, appointmentSlotRepository.count());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment", Integer.class));
    }

    private int submitConcurrent(CyclicBarrier barrier, String token, long offerId, boolean registered, int offset)
            throws Exception {
        var date = futureVisitDate().plusMinutes(offset);
        var body = registered ? createUserOrderRequest(offerId, date)
                : createGuestOrderRequest("Guest", "Example", "guest@example.com", offerId, date);
        var request = post(registered ? "/orders" : "/guestorders")
                .header("Idempotency-Key", idempotencyKey("parallel-" + offset))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        if (registered) {
            request.header("Authorization", "Bearer " + token);
        }
        barrier.await(5, TimeUnit.SECONDS);
        var response = mockMvc.perform(request).andReturn().getResponse();
        if (response.getStatus() == 409) {
            assertThat(response.getContentAsString()).contains("APPOINTMENT_SLOT_TAKEN");
        }
        return response.getStatus();
    }

    @Test
    void lastBookableDayMatchesTheLastMonthAndStillRequiresTheBufferToFit() throws Exception {
        long id = firstOfferId();
        jdbc.update("UPDATE offer SET duration_minutes=35, buffer_minutes=10 WHERE id_offer=?", id);
        mockMvc.perform(get(AVAILABILITY, id, "2027-12-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[?(@.available == true)]", org.hamcrest.Matchers.hasSize(42)))
                .andExpect(jsonPath("$.slots[41].time").value("19:15"))
                .andExpect(jsonPath("$.slots[41].available").value(true))
                .andExpect(jsonPath("$.slots[42].available").value(false));
        mockMvc.perform(get("/appointments/availability/monthly").param("offerId", Long.toString(id))
                        .param("month", "2027-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[30].availableStartCount").value(42));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void firstDayOutsideTheHorizonLeavesNoBookingAndTheLastDayCanStillBeBooked(boolean registered)
            throws Exception {
        long id = firstOfferId();
        String key = idempotencyKey("horizon");
        var start = LocalDateTime.parse("2028-01-01T12:00");
        var body = registered ? createUserOrderRequest(id, start)
                : createGuestOrderRequest("Guest", "Example", "guest@example.com", id, start);
        var request = post(registered ? "/orders" : "/guestorders")
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON);
        if (registered) {
            request.header("Authorization", "Bearer " + createJwtTokenForUser("johndoe@example.com"));
        }

        for (String invalid : new String[]{"2028-01-01T12:00", "9999-12-31T12:00", "+10000-01-01T12:00"}) {
            body.put("visitDate", invalid);
            mockMvc.perform(request.content(objectMapper.writeValueAsBytes(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Rezerwacja jest możliwa maksymalnie do 31.12.2027."))
                    .andExpect(jsonPath("$.status").value("BAD_REQUEST"));
            assertThat(jdbc.queryForObject("""
                    SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)
                         + (SELECT COUNT(*) FROM payment) + (SELECT COUNT(*) FROM appointment_slot)
                         + (SELECT COUNT(*) FROM idempotency_request)
                    """, Long.class)).isZero();
        }

        body.put("visitDate", "2027-12-31T12:00");
        byte[] valid = objectMapper.writeValueAsBytes(body);
        mockMvc.perform(request.content(valid)).andExpect(status().isCreated());
        mockMvc.perform(request.content(valid)).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Long.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Long.class)).isEqualTo(6);
        mockMvc.perform(get(AVAILABILITY, id, "2027-12-31"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[12].available").value(false));
    }

    @Test
    void publicAvailabilityUsesExactlyTwoReadsOnEmptyAndFullDays() throws Exception {
        long id = firstOfferId();
        jdbc.update("UPDATE offer SET duration_minutes=35,buffer_minutes=10 WHERE id_offer=?", id);
        var empty = SqlStatementRecorder.measure(() -> mockMvc.perform(get(AVAILABILITY, id, "2026-12-15"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.offerId").value(id))
                .andExpect(jsonPath("$.timeZone").value("Europe/Warsaw"))
                .andExpect(jsonPath("$.intervalMinutes").value(15))
                .andExpect(jsonPath("$.closed").value(false))
                .andExpect(jsonPath("$.slots.length()").value(44))
                .andExpect(jsonPath("$.slots[0].time").value("09:00"))
                .andExpect(jsonPath("$.slots[0].available").value(true))
                .andExpect(jsonPath("$.slots[41].available").value(true))
                .andExpect(jsonPath("$.slots[42].available").value(false))
                .andExpect(jsonPath("$.slots[43].time").value("19:45"))
                .andExpect(jsonPath("$.bufferMinutes").doesNotExist()).andReturn());
        assertThat(empty.statements()).hasSize(2);
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (123,'2026-01-01','2026-12-15 09:00','Cut',20,'NOWE')
                """);
        jdbc.update("INSERT INTO appointment_slot(visit_date,id_order) VALUES ('2026-12-15 09:40',123)");
        mockMvc.perform(get(AVAILABILITY, id, "2026-12-15"))
                .andExpect(jsonPath("$.slots[0].available").value(false))
                .andExpect(jsonPath("$.slots[1].available").value(false))
                .andExpect(jsonPath("$.slots[2].available").value(false))
                .andExpect(jsonPath("$.slots[3].available").value(true));
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+5 FROM offsets WHERE n < 655)
                SELECT TIMESTAMPADD(MINUTE,n,'2026-12-15 09:00:00'),123 FROM offsets WHERE n <> 40
                """);
        var full = SqlStatementRecorder.measure(() -> mockMvc.perform(get(AVAILABILITY, id, "2026-12-15"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[?(@.available == true)]").isEmpty())
                .andReturn());
        assertThat(full.statements()).isEqualTo(empty.statements());
        var plan = jdbc.queryForMap("""
                EXPLAIN SELECT visit_date FROM appointment_slot WHERE visit_date >= ? AND visit_date < ?
                """, "2026-12-15", "2026-12-16");
        assertThat(plan.get("key")).isEqualTo("uq_appointment_slot_visit_date");
        assertThat(plan.get("Extra").toString()).contains("Using index");
    }

    @Test
    void rejectsInvalidDatesAndUnknownOffersAndMarksElapsedStarts() throws Exception {
        long id = firstOfferId();
        mockMvc.perform(get(AVAILABILITY, id, "2026-01-16"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[16].available").value(false))
                .andExpect(jsonPath("$.slots[17].available").value(true));
        for (String sunday : new String[]{"2026-03-29", "2026-10-25"}) {
            mockMvc.perform(get(AVAILABILITY, id, sunday)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.closed").value(true)).andExpect(jsonPath("$.slots").isEmpty());
        }
        mockMvc.perform(get(AVAILABILITY, id, "2026-01-15")).andExpect(status().isBadRequest());
        mockMvc.perform(get(AVAILABILITY, id, "bad")).andExpect(status().isBadRequest());
        mockMvc.perform(get(AVAILABILITY, 0, "2026-12-15")).andExpect(status().isBadRequest());
        mockMvc.perform(get(AVAILABILITY, Long.MAX_VALUE, "2026-12-15")).andExpect(status().isNotFound());
        mockMvc.perform(get("/appointments/availability")).andExpect(status().isBadRequest());
    }
}
