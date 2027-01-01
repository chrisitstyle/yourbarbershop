package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;

import java.time.LocalDate;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Confirms on MySQL the key matching and replay rules described in the OpenAPI document. */
class IdempotencyKeySemanticsIntegrationTest extends BaseIntegrationTest {

    private static final String ORDERS = "/orders";
    private static final String GUEST_ORDERS = "/guestorders";
    private static final String ADMIN_APPOINTMENTS = "/admin/appointments";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mockMvc;
    private long adminId;
    private long customerId;
    private long offerId;
    private LocalDate visitDay;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        adminId = queryForNumber("SELECT id_user FROM user WHERE email = 'admin@test.com'");
        customerId = queryForNumber("SELECT id_user FROM user WHERE email = 'johndoe@example.com'");
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        // The fixed clock points to a Friday, so this Thursday is an open day.
        visitDay = LocalDate.now(clock.withZone(BUSINESS_ZONE)).plusDays(20);
    }

    @ParameterizedTest
    @ValueSource(strings = {ORDERS, GUEST_ORDERS, ADMIN_APPOINTMENTS})
    void bookingKeysDifferingOnlyInLetterCaseAreTheSameKey(String path) throws Exception {
        MockHttpServletResponse original = book(path, "Booking-Key-A", "10:00");
        MockHttpServletResponse replay = book(path, "booking-key-a", "10:00");
        MockHttpServletResponse changedRequest = book(path, "BOOKING-KEY-A", "12:00");

        assertThat(original.getStatus()).isEqualTo(201);
        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(replay.getContentAsString()).isEqualTo(original.getContentAsString());
        assertThat(replay.getHeader("Location")).isEqualTo(original.getHeader("Location"));
        assertThat(changedRequest.getStatus()).isEqualTo(409);
        assertThat(bookingCount()).isEqualTo(1);
        assertThat(queryForNumber("SELECT COUNT(*) FROM idempotency_request")).isEqualTo(1);
    }

    @Test
    void reschedulingKeysDifferingOnlyInLetterCaseAreTheSameKey() throws Exception {
        String reschedulePath = bookForRescheduling();

        MockHttpServletResponse original = move(reschedulePath, "Move-Key-A", "12:00", 0);
        MockHttpServletResponse replay = move(reschedulePath, "move-key-a", "12:00", 0);
        MockHttpServletResponse changedRequest = move(reschedulePath, "MOVE-KEY-A", "13:00", 1);

        assertThat(original.getStatus()).isEqualTo(200);
        assertThat(replay.getStatus()).isEqualTo(200);
        assertThat(replay.getContentAsString()).isEqualTo(original.getContentAsString());
        assertThat(changedRequest.getStatus()).isEqualTo(409);
    }

    @Test
    void sameKeyIsIndependentForEachOperation() throws Exception {
        assertThat(book(ORDERS, "shared-key", "10:00").getStatus()).isEqualTo(201);
        assertThat(book(GUEST_ORDERS, "shared-key", "12:00").getStatus()).isEqualTo(201);
        assertThat(book(ADMIN_APPOINTMENTS, "shared-key", "14:00").getStatus()).isEqualTo(201);
        assertThat(bookingCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {ORDERS, GUEST_ORDERS})
    void rejectedCustomerBookingLeavesTheKeyAvailableForAnotherRequest(String path) throws Exception {
        assertThat(book(path, "occupying-key", "10:00").getStatus()).isEqualTo(201);

        assertThat(book(path, "retried-key", "10:00").getStatus()).isEqualTo(409);
        assertThat(book(path, "retried-key", "12:00").getStatus()).isEqualTo(201);
    }

    @Test
    void rejectedAdministratorCommandsKeepTheKeyBoundToTheOriginalRequest() throws Exception {
        String reschedulePath = bookForRescheduling();
        assertThat(book(ADMIN_APPOINTMENTS, "occupying-key", "12:00").getStatus()).isEqualTo(201);

        assertThat(book(ADMIN_APPOINTMENTS, "bound-booking", "12:00").getStatus()).isEqualTo(409);
        assertThat(book(ADMIN_APPOINTMENTS, "bound-booking", "14:00").getStatus()).isEqualTo(409);
        assertThat(move(reschedulePath, "bound-move", "12:00", 0).getStatus()).isEqualTo(409);
        assertThat(move(reschedulePath, "bound-move", "14:00", 0).getStatus()).isEqualTo(409);

        // The requested starts are free, so only the keys caused the conflicts above.
        assertThat(move(reschedulePath, "fresh-move", "14:00", 0).getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {ORDERS, GUEST_ORDERS})
    void customerReplayReturnsTheOriginalResultAfterCancellation(String path) throws Exception {
        MockHttpServletResponse original = book(path, "cancelled-key", "10:00");
        cancelAllBookings();

        MockHttpServletResponse replay = book(path, "cancelled-key", "10:00");

        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(replay.getContentAsString()).isEqualTo(original.getContentAsString());
    }

    @Test
    void administratorReplayReturnsTheCurrentBookingButTheOriginalMove() throws Exception {
        String reschedulePath = bookForRescheduling();
        String originalMove = move(reschedulePath, "first-move", "12:00", 0).getContentAsString();
        assertThat(move(reschedulePath, "second-move", "14:00", 1).getStatus()).isEqualTo(200);

        assertThat(move(reschedulePath, "first-move", "12:00", 0).getContentAsString()).isEqualTo(originalMove);
        assertThat(book(ADMIN_APPOINTMENTS, "rescheduled-booking", "10:00").getContentAsString())
                .contains(visitDay + "T14:00:00");
        cancelAllBookings();
        assertThat(book(ADMIN_APPOINTMENTS, "rescheduled-booking", "10:00").getContentAsString())
                .contains("ANULOWANE");
    }

    @Test
    void administratorReplayOfADeletedBookingIsNotFound() throws Exception {
        assertThat(book(ADMIN_APPOINTMENTS, "deleted-booking", "10:00").getStatus()).isEqualTo(201);
        long guestOrderId = queryForNumber("SELECT MAX(id_guest_order) FROM guest_order");
        cancelAllBookings();
        int deletionStatus = mockMvc.perform(delete("/guestorders/{id}", guestOrderId)
                .with(authenticatedAs(adminId, "admin@test.com", Role.ADMIN))).andReturn().getResponse().getStatus();
        assertThat(deletionStatus).isEqualTo(204);

        assertThat(book(ADMIN_APPOINTMENTS, "deleted-booking", "10:00").getStatus()).isEqualTo(404);
    }

    private String bookForRescheduling() throws Exception {
        MockHttpServletResponse booking = book(ADMIN_APPOINTMENTS, "rescheduled-booking", "10:00");
        assertThat(booking.getStatus()).isEqualTo(201);
        String location = Objects.requireNonNull(booking.getHeader("Location"));
        return location.replace("/calendar/", "/") + "/reschedule";
    }

    private MockHttpServletResponse book(String path, String key, String time) throws Exception {
        String start = visitDay + "T" + time + ":00";
        String body = switch (path) {
            case ORDERS -> """
                    {"idOffer":%d,"visitDate":"%s","paymentMethod":"GOTOWKA"}
                    """.formatted(offerId, start);
            case GUEST_ORDERS -> """
                    {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"anna@example.com",
                     "idOffer":%d,"visitDate":"%s","paymentMethod":"GOTOWKA"}
                    """.formatted(offerId, start);
            default -> """
                    {"offerId":%d,"start":"%s","sendConfirmation":false,
                     "customer":{"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700"}}
                    """.formatted(offerId, start);
        };
        return send(path, key, body);
    }

    private MockHttpServletResponse move(String path, String key, String time, long expectedVersion) throws Exception {
        return send(path, key, """
                {"newStart":"%sT%s:00","expectedVersion":%d,"sendNotification":false}
                """.formatted(visitDay, time, expectedVersion));
    }

    private MockHttpServletResponse send(String path, String key, String body) throws Exception {
        RequestPostProcessor caller = path.equals(ORDERS)
                ? authenticatedAs(customerId, "johndoe@example.com", Role.USER)
                : authenticatedAs(adminId, "admin@test.com", Role.ADMIN);
        return mockMvc.perform(post(path).with(caller).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private static RequestPostProcessor authenticatedAs(long userId, String email, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, email, "", role);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private void cancelAllBookings() {
        jdbc.update("UPDATE user_order SET order_status = 'ANULOWANE'");
        jdbc.update("UPDATE guest_order SET order_status = 'ANULOWANE'");
    }

    private long bookingCount() {
        return queryForNumber("SELECT (SELECT COUNT(*) FROM user_order) + (SELECT COUNT(*) FROM guest_order)");
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
