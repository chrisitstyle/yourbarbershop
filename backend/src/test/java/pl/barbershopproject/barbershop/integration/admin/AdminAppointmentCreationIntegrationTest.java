package pl.barbershopproject.barbershop.integration.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

class AdminAppointmentCreationIntegrationTest extends BaseIntegrationTest {
    private static final String PATH = "/admin/appointments";
    private static final String GUEST = """
            {"type":"GUEST","firstName":"Alicja","lastName":"Kowal","phone":"500600700","email":null}
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private CacheManager cacheManager;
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
        monday = LocalDate.now(BUSINESS_ZONE).plusWeeks(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        jdbc.update("UPDATE offer SET duration_minutes = 35, buffer_minutes = 10 WHERE id_offer = ?", offerId);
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
        var orders = java.util.Objects.requireNonNull(cacheManager.getCache("orders"));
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

    private long userId(String address) {
        return jdbc.queryForObject("SELECT id_user FROM user WHERE email = ?", Long.class, address);
    }

    private String registered() {
        return "{\"type\":\"REGISTERED\",\"userId\":" + customerId + "}";
    }

    private String payload(String time, String customer, boolean confirmation) {
        return """
                {"offerId":%d,"start":"%sT%s:00","sendConfirmation":%b,"customer":%s}
                """.formatted(offerId, monday, time, confirmation, customer);
    }

    private MockHttpServletRequestBuilder create(String key, String body) {
        return post(PATH).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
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
