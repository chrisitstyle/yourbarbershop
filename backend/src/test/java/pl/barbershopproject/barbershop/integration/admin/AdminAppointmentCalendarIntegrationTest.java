package pl.barbershopproject.barbershop.integration.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminAppointmentCalendarIntegrationTest extends BaseIntegrationTest {
    private static final String PATH = "/admin/appointments/calendar";
    private static final String RANGE = "\"from\":\"2026-12-28\",\"to\":\"2026-12-29\"";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @MockitoSpyBean private JdbcClient jdbcClient;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void deniesAnonymousAccess() throws Exception {
        mvc.perform(get(PATH).param("from", "2026-12-28").param("to", "2026-12-29"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(authorities = "USER")
    void deniesCustomerAccess() throws Exception {
        mvc.perform(get(PATH).param("from", "2026-12-28").param("to", "2026-12-29"))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON).content("{" + RANGE + "}"))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/guest-order/42001")).andExpect(status().isForbidden());
    }

    @Test
    void deniesAnonymousSearchAndDetails() throws Exception {
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON).content("{" + RANGE + "}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/order/42001")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void searchesWithinTheRangeAndKeepsContactDataOutOfTheResponse() throws Exception {
        insertGuest(42011, "2026-12-28 10:00:00", 35, 10, "NOWE");
        insertGuest(42012, "2026-12-28 11:00:00", 35, 10, "ANULOWANE");
        insertGuest(42013, "2026-12-27 23:20:00", 35, 10, "ANULOWANE");
        jdbc.update("UPDATE guest_order SET firstname='Łukasz', phonenumber='+48 500-600-700' WHERE id_guest_order=42011");
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"query\":\"lukasz kow\",\"serviceName\":\"Cut\",\"paymentMethod\":\"MISSING\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.appointments.length()").value(1))
                .andExpect(jsonPath("$.appointments[0].id").value("guest-order:42011"))
                .andExpect(jsonPath("$.serviceNames[0]").value("Cut"))
                .andExpect(content().string(not(containsString("calendar@example.com"))))
                .andExpect(content().string(not(containsString("500-600-700"))));
        verify(jdbcClient, times(1)).sql(contains("UNION ALL"));
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"query\":\"500 600 700\",\"includeCancelled\":true,\"appointmentStatus\":\"ANULOWANE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments.length()").value(1))
                .andExpect(jsonPath("$.appointments[0].id").value("guest-order:42012"))
                .andExpect(jsonPath("$.appointments[0].blockedUntil").value("2026-12-28T11:35:00"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void validatesSearchWithoutEchoingTheQueryAndReadsOnlyRequestedDetails() throws Exception {
        insertGuest(42021, "2026-12-28 11:00:00", 35, 10, "ANULOWANE");
        String query = "sensitive".repeat(16);
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"query\":\"" + query + "\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().string(not(containsString(query))));
        mvc.perform(get(PATH + "/guest-order/42021"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.customerType").value("GUEST"))
                .andExpect(jsonPath("$.customer.email").value("calendar@example.com"))
                .andExpect(jsonPath("$.durationMinutes").value(35))
                .andExpect(jsonPath("$.bufferMinutes").value(10))
                .andExpect(jsonPath("$.bookedPrice").value(49))
                .andExpect(jsonPath("$.appointmentStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.paymentStatus").doesNotExist());
        mvc.perform(get(PATH + "/order/42021")).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @CsvSource({"2026-12-28,2026-12-28", "2026-12-28,2026-12-27", "2026-12-28,2027-02-09", "2026-02-30,2026-03-03"})
    @WithMockUser(authorities = "ADMIN")
    void rejectsInvalidRange(String from, String to) throws Exception {
        mvc.perform(get(PATH).param("from", from).param("to", to)).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void returnsBothSourcesIncludingBufferOnlyOverlapUsingOneProjection() throws Exception {
        jdbc.update("""
                INSERT INTO user_order(id_order,id_user,order_date,visit_date,booked_offer_name,booked_offer_price,
                                       booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                SELECT 42001,id_user,'2026-01-01','2026-12-27 21:00:00','Historical service',49,165,30,'ZREALIZOWANE'
                FROM `user` WHERE email='johndoe@example.com'
                """);
        insertGuest(42001, "2026-12-27 23:45:00", 35, 10, "NOWE");
        insertGuest(42002, "2026-12-27 20:30:00", 180, 30, "NOWE");
        insertGuest(42003, "2026-12-28 10:00:00", 35, 10, "ANULOWANE");
        insertGuest(42004, "2026-12-29 00:00:00", 35, 10, "NOWE");

        var measured = SqlStatementRecorder.measure(() -> mvc.perform(get(PATH)
                        .param("from", "2026-12-28").param("to", "2026-12-29"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Warsaw"))
                .andExpect(jsonPath("$.openingHours.MONDAY.open").value("09:00"))
                .andExpect(jsonPath("$.openingHours.SUNDAY.closed").value(true))
                .andExpect(jsonPath("$.appointments.length()").value(2))
                .andExpect(jsonPath("$.appointments[0].id").value("order:42001"))
                .andExpect(jsonPath("$.appointments[0].customerDisplayName").value("John D."))
                .andExpect(jsonPath("$.appointments[0].appointmentStatus").value("ZREALIZOWANE"))
                .andExpect(jsonPath("$.appointments[0].end").value("2026-12-27T23:45:00"))
                .andExpect(jsonPath("$.appointments[0].blockedUntil").value("2026-12-28T00:15:00"))
                .andExpect(jsonPath("$.appointments[1].id").value("guest-order:42001"))
                .andExpect(jsonPath("$.appointments[1].customerDisplayName").value("Jan K."))
                .andExpect(jsonPath("$.appointments[1].end").value("2026-12-28T00:20:00"))
                .andExpect(content().string(not(containsString("@example.com"))))
                .andExpect(content().string(not(containsString("500600700")))).andReturn());
        assertThat(measured.statements()).isEmpty();
        verify(jdbcClient).sql(contains("UNION ALL"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void acceptsAFullMonthGridAndRejectsMissingBound() throws Exception {
        mvc.perform(get(PATH).param("from", "2026-12-28").param("to", "2027-02-08"))
                .andExpect(status().isOk());
        mvc.perform(get(PATH).param("from", "2026-12-28")).andExpect(status().isBadRequest());
    }

    private void insertGuest(long id, String start, int duration, int buffer, String status) {
        jdbc.update("""
                INSERT INTO guest_order(id_guest_order,firstname,lastname,phonenumber,email,
                     order_date,visit_date,booked_offer_name,booked_offer_price,
                     booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                VALUES (?,'Jan','Kowal','500600700','calendar@example.com','2026-01-01',?,'Cut',49,?,?,?)
                """, id, start, duration, buffer, status);
    }
}
