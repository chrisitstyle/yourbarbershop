package pl.barbershopproject.barbershop.integration.appointment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Compares the public calendar with committed customer bookings against the same occupied interval. */
class AppointmentParityIntegrationTest extends BaseIntegrationTest {
    private static final LocalDate DAY = LocalDate.of(2028, 2, 29);
    private static final LocalDateTime NOON = DAY.atTime(12, 0);
    private static final String EMAIL = "johndoe@example.com";

    // The leap-day matrix must run with 2028 inside the salon's booking horizon.
    @TestBean(name = "fixedClock", methodName = "leapDayReference")
    private Clock leapDayClock;

    static Clock leapDayReference() {
        return Clock.fixed(Instant.parse("2027-01-15T12:00:00Z"), ZoneOffset.UTC);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @MockitoBean private EmailSenderService email;
    private MockMvc mvc;
    private long offerId;
    private UserPrincipal customer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        offerId = jdbc.queryForObject("SELECT MIN(id_offer) FROM offer", Long.class);
        long customerId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email = ?", Long.class, EMAIL);
        customer = new UserPrincipal(customerId, EMAIL, "", Role.USER);
    }

    @ParameterizedTest(name = "{0} min service + {1} min buffer")
    @CsvSource({"5,0", "5,10", "5,30", "35,0", "35,10", "35,30", "180,0", "180,10", "180,30"})
    void everyQuarterHourMatchesTheWriteOutcome(int duration, int buffer) throws Exception {
        jdbc.update("UPDATE offer SET duration_minutes=?, buffer_minutes=? WHERE id_offer=?", duration, buffer, offerId);
        reserveGuestAtNoon();
        JsonNode day = dailyAvailability();
        assertThat(day.propertyNames()).containsExactlyInAnyOrder(
                "offerId", "date", "timeZone", "intervalMinutes", "closed", "slots");
        JsonNode starts = day.get("slots");
        assertThat(starts.size()).isEqualTo(44);

        for (int i = 0; i < starts.size(); i++) {
            LocalDateTime start = DAY.atTime(9, 0).plusMinutes(15L * i);
            LocalDateTime end = start.plusMinutes(duration + buffer);
            boolean withinHours = !end.isAfter(DAY.atTime(20, 0));
            boolean overlapsGuest = start.isBefore(NOON.plusMinutes(30)) && end.isAfter(NOON);
            JsonNode slot = starts.get(i);
            assertThat(slot.propertyNames()).containsExactlyInAnyOrder("time", "available");
            assertThat(slot.get("time").asString()).isEqualTo(start.toLocalTime().toString());
            assertThat(slot.get("available").asBoolean()).as("GET %s", start).isEqualTo(withinHours && !overlapsGuest);

            String key = "parity-" + i;
            ResultActions result = book(start.toString(), key);
            if (!withinHours) {
                result.andExpect(status().isBadRequest());
            } else if (overlapsGuest) {
                result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
            } else {
                byte[] response = result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
                long orderId = json.readTree(response).get("orderId").asLong();
                assertCommittedBooking(orderId, start, duration, buffer);
                // Restore the exact occupancy seen by GET before trying the next alternative.
                jdbc.update("DELETE FROM idempotency_request WHERE idempotency_key=?", key);
                jdbc.update("DELETE FROM user_order WHERE id_order=?", orderId);
            }
            assertOnlyOriginalGuestRemains(start);
        }
        assertThat(dailyAvailability()).isEqualTo(day);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-14T13:15", "2027-01-15T13:00", "2027-01-17T12:00",
            "2028-02-29T08:45", "2028-02-29T09:05", "2028-02-29T09:15:01", "2028-02-29T09:15:00.000001"})
    void invalidStartsNeverLeaveAnOrderPaymentSlotOrRequest(String start) throws Exception {
        book(start, "invalid-time").andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM payment)
                     + (SELECT COUNT(*) FROM appointment_slot) + (SELECT COUNT(*) FROM idempotency_request)
                """, Long.class)).isZero();
    }

    @Test
    void customerBookingChangesMonthlyCapacityUntilCancellationAndAllowsRebooking() throws Exception {
        jdbc.update("UPDATE offer SET duration_minutes=180, buffer_minutes=30 WHERE id_offer=?", offerId);
        JsonNode before = dailyAvailability();
        assertThat(before.get("slots").get(12).get("available").asBoolean()).isTrue();
        assertLeapDaySummary("AVAILABLE", 31);

        long firstId = bookedAtNoon("initial-booking");
        assertCommittedBooking(firstId, NOON, 180, 30);
        // Only 15:30 through 16:30 fit after the hold. These five starts represent just one more visit.
        assertThat(dailyAvailability().get("slots").valueStream().filter(slot -> slot.get("available").asBoolean())
                .map(slot -> slot.get("time").asString())).containsExactly("15:30", "15:45", "16:00", "16:15", "16:30");
        assertLeapDaySummary("LIMITED", 5);
        book(NOON.toString(), "duplicate").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Long.class)).isOne();
        assertCommittedBooking(firstId, NOON, 180, 30);

        long adminId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email='admin@test.com'", Long.class);
        var admin = new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN);
        mvc.perform(post("/admin/orders/{id}/cancel", firstId).param("expectedVersion", "0")
                        .with(authentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Long.class)).isZero();
        assertThat(dailyAvailability()).isEqualTo(before);
        assertLeapDaySummary("AVAILABLE", 31);
        long secondId = bookedAtNoon("new-booking");
        assertThat(secondId).isNotEqualTo(firstId);
        assertCommittedBooking(secondId, NOON, 180, 30);
        assertThat(jdbc.queryForObject("SELECT order_status FROM user_order WHERE id_order=?", String.class, firstId))
                .isEqualTo("ANULOWANE");
    }

    private long bookedAtNoon(String key) throws Exception {
        byte[] response = book(NOON.toString(), key).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response).get("orderId").asLong();
    }

    private void assertLeapDaySummary(String status, int count) throws Exception {
        mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", "2028-02"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$.offerId").value(offerId))
                .andExpect(jsonPath("$.month").value("2028-02"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Warsaw"))
                .andExpect(jsonPath("$.days.length()").value(29))
                .andExpect(jsonPath("$.days[28].length()").value(3))
                .andExpect(jsonPath("$.days[28].date").value(DAY.toString()))
                .andExpect(jsonPath("$.days[28].status").value(status))
                .andExpect(jsonPath("$.days[28].availableStartCount").value(count));
    }

    private JsonNode dailyAvailability() throws Exception {
        byte[] response = mvc.perform(get("/appointments/availability")
                        .param("offerId", Long.toString(offerId)).param("date", DAY.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private ResultActions book(String start, String key) throws Exception {
        var principal = UsernamePasswordAuthenticationToken.authenticated(customer, null, customer.getAuthorities());
        return mvc.perform(post("/orders").with(authentication(principal)).header("Idempotency-Key", key)
                .contentType("application/json").content("""
                        {"idOffer":%d,"visitDate":"%s","paymentMethod":"GOTOWKA"}
                        """.formatted(offerId, start)));
    }

    private void reserveGuestAtNoon() {
        jdbc.update("""
                INSERT INTO guest_order(id_guest_order, firstname, lastname, phonenumber, order_date,
                    visit_date, booked_offer_name, booked_offer_price, order_status)
                VALUES (123,'Jan','Kowal','500600700','2028-01-01',?,'Cut',20,'NOWE')
                """, NOON);
        for (int offset = 0; offset < 30; offset += 5) {
            jdbc.update("INSERT INTO appointment_slot(visit_date,id_guest_order) VALUES (?,123)", NOON.plusMinutes(offset));
        }
    }

    private void assertCommittedBooking(long orderId, LocalDateTime start, int duration, int buffer) {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM user_order o JOIN payment p ON p.id_order=o.id_order
                WHERE o.id_order=? AND o.id_user=? AND o.visit_date=? AND o.order_status='NOWE'
                AND o.booked_offer_duration_minutes=? AND o.booked_offer_buffer_minutes=?
                AND p.payment_status='NIE_WYMAGANA'
                """, Long.class, orderId, customer.userId(), start, duration, buffer)).as("POST %s", start).isOne();
        List<LocalDateTime> actual = jdbc.query("""
                SELECT visit_date FROM appointment_slot WHERE id_order=? AND id_guest_order IS NULL ORDER BY visit_date
                """, (rs, row) -> rs.getObject(1, LocalDateTime.class), orderId);
        assertThat(actual).containsExactlyElementsOf(IntStream.range(0, (duration + buffer) / 5)
                .mapToObj(index -> start.plusMinutes(5L * index)).toList());
    }

    private void assertOnlyOriginalGuestRemains(LocalDateTime start) {
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM payment)
                     + (SELECT COUNT(*) FROM idempotency_request)
                """, Long.class)).as("Residual data after %s", start).isZero();
        assertThat(jdbc.queryForList("SELECT id_guest_order FROM appointment_slot", Long.class))
                .hasSize(6).containsOnly(123L);
    }
}
