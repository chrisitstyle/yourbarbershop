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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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

    @Test
    @WithMockUser(authorities = "ADMIN")
    void searchOrdersTiesByTypedIdAndDetailsUseBookedValuesInsteadOfTheCurrentOffer() throws Exception {
        jdbc.update("""
                INSERT INTO user_order(id_order,id_user,id_offer,order_date,visit_date,booked_offer_name,
                       booked_offer_price,booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                SELECT 42031,u.id_user,o.id_offer,'2026-01-01','2026-12-28 10:00:00','Historical',49,35,10,'NOWE'
                FROM `user` u CROSS JOIN offer o WHERE u.email='johndoe@example.com' AND o.kind='dreadlocks'
                """);
        jdbc.update("""
                INSERT INTO payment(id_order,payment_method,payment_status,amount,currency,created_at,paid_at)
                VALUES (42031,'KARTA_ONLINE','OPLACONA',49,'PLN','2026-01-01','2026-01-01')
                """);
        insertGuest(42031, "2026-12-28 10:00:00", 30, 0, "ANULOWANE");
        insertGuest(42032, "2026-12-28 09:00:00", 30, 0, "NOWE");

        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"includeCancelled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments[*].id", org.hamcrest.Matchers.contains(
                        "guest-order:42032", "guest-order:42031", "order:42031")))
                .andExpect(jsonPath("$.appointments[1].canReschedule").value(false));
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {%s,"paymentMethod":"KARTA_ONLINE","paymentStatus":"OPLACONA","appointmentStatus":"NOWE"}
                                """.formatted(RANGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments.length()").value(1))
                .andExpect(jsonPath("$.appointments[0].length()").value(9))
                .andExpect(jsonPath("$.appointments[0].id").value("order:42031"))
                .andExpect(jsonPath("$.appointments[0].customerDisplayName").value("John D."))
                .andExpect(jsonPath("$.appointments[0].serviceName").value("Historical"))
                .andExpect(jsonPath("$.appointments[0].appointmentStatus").value("NOWE"))
                .andExpect(jsonPath("$.appointments[0].start").value("2026-12-28T10:00:00"))
                .andExpect(jsonPath("$.appointments[0].end").value("2026-12-28T10:35:00"))
                .andExpect(jsonPath("$.appointments[0].blockedUntil").value("2026-12-28T10:45:00"))
                .andExpect(jsonPath("$.appointments[0].version").value(0))
                .andExpect(jsonPath("$.appointments[0].canReschedule").value(true));
        mvc.perform(get(PATH + "/order/42031"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id":"order:42031","customerType":"REGISTERED",
                         "customer":{"firstName":"John","lastName":"Doe","phone":null,"email":"johndoe@example.com"},
                         "timeZone":"Europe/Warsaw","start":"2026-12-28T10:00:00","end":"2026-12-28T10:35:00",
                         "durationMinutes":35,"bufferMinutes":10,"serviceName":"Historical","bookedPrice":49,
                         "currency":"PLN","appointmentStatus":"NOWE","paymentMethod":"KARTA_ONLINE",
                         "paymentStatus":"OPLACONA","version":0,"canReschedule":true,"restriction":null}
                        """, JsonCompareMode.STRICT));
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"paymentStatus\":\"WYGASLA\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.appointments").isEmpty())
                .andExpect(jsonPath("$.serviceNames", org.hamcrest.Matchers.containsInAnyOrder("Cut", "Historical")));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void missingUserAndPaymentDoNotHideTheVisitOrAllowRescheduling() throws Exception {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (42041,'2026-01-01','2026-12-28 11:00:00','Historical',49,'NOWE')
                """);
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"paymentStatus\":\"MISSING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments[0].id").value("order:42041"))
                .andExpect(jsonPath("$.appointments[0].customerDisplayName").isEmpty())
                .andExpect(jsonPath("$.appointments[0].canReschedule").value(false));
        mvc.perform(get(PATH + "/order/42041")).andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.email").isEmpty())
                .andExpect(jsonPath("$.paymentStatus").isEmpty())
                .andExpect(jsonPath("$.restriction").value("PAYMENT_NOT_ELIGIBLE"));
    }

    @ParameterizedTest
    @CsvSource({"appointmentStatus,ANULOWANE", "paymentMethod,UNKNOWN", "paymentStatus,UNKNOWN"})
    @WithMockUser(authorities = "ADMIN")
    void rejectsUnsupportedOrContradictoryFilters(String field, String value) throws Exception {
        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{%s,\"%s\":\"%s\"}".formatted(RANGE, field, value)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void missingPaymentFiltersMatchBothSourcesAndPreserveTheBookedBufferForCancelledDetails() throws Exception {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (42061,'2026-01-01','2026-12-28 11:00:00','Historical',49,'NOWE')
                """);
        insertGuest(42061, "2026-12-28 11:00:00", 35, 10, "ANULOWANE");
        insertGuest(42062, "2026-12-28 12:00:00", 30, 0, "NOWE");
        jdbc.update("""
                INSERT INTO payment(id_guest_order,payment_method,payment_status,amount,currency,created_at)
                VALUES (42062,'GOTOWKA','NIE_WYMAGANA',49,'PLN','2026-01-01')
                """);

        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {%s,"includeCancelled":true,"paymentMethod":"MISSING","paymentStatus":"MISSING"}
                                """.formatted(RANGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments[*].id", org.hamcrest.Matchers.contains(
                        "guest-order:42061", "order:42061")))
                .andExpect(jsonPath("$.appointments[0].blockedUntil").value("2026-12-28T11:35:00"))
                .andExpect(jsonPath("$.appointments[1].customerDisplayName").isEmpty());
        mvc.perform(get(PATH + "/guest-order/42061"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bufferMinutes").value(10))
                .andExpect(jsonPath("$.restriction").value("APPOINTMENT_NOT_FUTURE_OR_PLANNED"));
        mvc.perform(get(PATH + "/order/42061"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restriction").value("PAYMENT_NOT_ELIGIBLE"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void maximumDurationWithBufferIncludesOnlyVisitsEndingAfterTheLowerBound() throws Exception {
        insertGuest(42071, "2026-12-27 20:30:00", 180, 30, "NOWE");
        insertGuest(42072, "2026-12-27 20:35:00", 180, 30, "ZREALIZOWANE");

        mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + RANGE + ",\"includeCancelled\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointments.length()").value(1))
                .andExpect(jsonPath("$.appointments[0].id").value("guest-order:42072"))
                .andExpect(jsonPath("$.appointments[0].blockedUntil").value("2026-12-28T00:05:00"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void calendarReadsHaveBoundedSelectCounts(@Autowired TransactionTemplate transactions) {
        insertGuest(42051, "2026-12-28 09:00:00", 30, 0, "NOWE");
        insertGuest(42052, "2026-12-28 10:00:00", 30, 0, "NOWE");
        // Keep all three synchronous requests on one MySQL session to count both JDBC and ORM reads.
        transactions.executeWithoutResult(transaction -> {
            long before = selectCount();
            assertDoesNotThrow(() -> mvc.perform(get(PATH).param("from", "2026-12-28").param("to", "2026-12-29"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.appointments.length()").value(2)));
            long afterList = selectCount();
            assertDoesNotThrow(() -> mvc.perform(post(PATH + "/search").contentType(MediaType.APPLICATION_JSON)
                            .content("{" + RANGE + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.appointments.length()").value(2)));
            long afterSearch = selectCount();
            assertDoesNotThrow(() -> mvc.perform(get(PATH + "/guest-order/42051")).andExpect(status().isOk()));
            assertThat(afterList - before).as("list").isEqualTo(1);
            assertThat(afterSearch - afterList).as("search with service names").isEqualTo(2);
            assertThat(selectCount() - afterSearch).as("details").isEqualTo(1);
        });
    }

    private long selectCount() {
        return jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_select'", (rs, row) -> rs.getLong(2));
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
