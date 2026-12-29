package pl.barbershopproject.barbershop.integration.appointment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.Status;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;
import pl.barbershopproject.barbershop.offer.OfferRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MonthlyAppointmentAvailabilityIntegrationTest extends BaseIntegrationTest {
    @Autowired private AppointmentAvailabilityService availability;
    @Autowired private OfferRepository offers;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @MockitoSpyBean(name = "fixedClock") private Clock salonClock;
    @Autowired private WebApplicationContext context;
    private MockMvc mvc;
    private long offerId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        offerId = offers.findAll().getFirst().getIdOffer();
        jdbc.update("UPDATE offer SET duration_minutes=35, buffer_minutes=10 WHERE id_offer=?", offerId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-01", "2026-03", "2026-10", "2026-12", "2027-01", "2028-02", "2030-09"})
    void monthMatchesDailyStartsAndUsesTwoIndexedReads(String value) throws Exception {
        YearMonth month = YearMonth.parse(value);
        if (month.getYear() > 2027) {
            // Keep the original leap-year and month-length fixtures within the rolling horizon.
            Clock previousYear = Clock.fixed(month.atDay(1).minusYears(1).atStartOfDay(BUSINESS_ZONE).toInstant(), BUSINESS_ZONE);
            doReturn(previousYear).when(salonClock).withZone(BUSINESS_ZONE);
        }
        var measured = SqlStatementRecorder.measure(() -> availability.monthlyAvailability(offerId, month));
        assertThat(measured.statements()).hasSize(2);
        var summary = measured.result();
        assertThat(summary.days()).hasSize(month.lengthOfMonth());
        for (var day : summary.days()) {
            if (day.date().isBefore(java.time.LocalDate.of(2026, 1, 16))) {
                assertThat(day.status()).isEqualTo(Status.PAST);
                continue;
            }
            var daily = availability.availability(offerId, day.date());
            assertThat(day.availableStartCount()).isEqualTo((int) daily.slots().stream().filter(s -> s.available()).count());
            if (daily.closed()) assertThat(day.status()).isEqualTo(Status.CLOSED);
        }
        var plan = jdbc.queryForMap("EXPLAIN SELECT visit_date FROM appointment_slot WHERE visit_date >= ? AND visit_date < ?",
                month.atDay(1).atStartOfDay(), month.plusMonths(1).atDay(1).atStartOfDay());
        assertThat(plan.get("key")).isEqualTo("uq_appointment_slot_visit_date");
        assertThat(plan.get("Extra").toString()).contains("Using index");
    }

    @Test
    void publicEndpointExposesOnlyCalendarFieldsAndValidatesParameters() throws Exception {
        var measured = SqlStatementRecorder.measure(() -> mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", "2026-12"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.days.length()").value(31))
                .andExpect(jsonPath("$.timeZone").value("Europe/Warsaw"))
                .andExpect(jsonPath("$.days[0].slots").doesNotExist())
                .andExpect(jsonPath("$.bufferMinutes").doesNotExist()).andReturn());
        assertThat(measured.statements()).hasSize(2);
        for (String invalid : new String[]{"2025-12", "bad", "2026-13", "0000-01"}) {
            mvc.perform(get("/appointments/availability/monthly").param("offerId", "" + offerId)
                    .param("month", invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "0").param("month", "2026-12"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "9223372036854775807").param("month", "2026-12"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/appointments/availability/monthly/other")).andExpect(status().isUnauthorized());
    }

    @Test
    void overlappingStartsAreNotIndependentAppointmentsAndBusyMonthStillUsesTwoReads() throws Exception {
        jdbc.update("UPDATE offer SET duration_minutes=180,buffer_minutes=30 WHERE id_offer=?", offerId);
        var limited = availability.monthlyAvailability(offerId, YearMonth.of(2026, 12)).days().get(11);
        assertThat(limited.availableStartCount()).isEqualTo(19);
        assertThat(limited.status()).isEqualTo(Status.LIMITED);
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (123,'2026-01-01','2026-12-15 09:00','Cut',20,'NOWE')
                """);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM offsets WHERE n < 30)
                SELECT TIMESTAMPADD(HOUR,h,TIMESTAMPADD(DAY,n,'2026-12-01 00:00:00')),123 FROM offsets
                CROSS JOIN (SELECT 10 h UNION ALL SELECT 13 UNION ALL SELECT 16 UNION ALL SELECT 19) busy
                """);
        var measured = SqlStatementRecorder.measure(() -> availability.monthlyAvailability(offerId, YearMonth.of(2026, 12)));
        assertThat(measured.statements()).hasSize(2);
        assertThat(measured.result().days().get(14).status()).isEqualTo(Status.FULL);
        assertThat(measured.result().days()).noneMatch(day -> day.availableStartCount() > 0);
        jdbc.update("DELETE FROM appointment_slot WHERE id_order=123");
        assertThat(availability.monthlyAvailability(offerId, YearMonth.of(2026, 12)).days().get(11).status())
                .isEqualTo(Status.LIMITED);
    }

    @Test
    void lastSupportedMonthIncludesItsLastDay() throws Exception {
        mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", "2027-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[30].date").value("2027-12-31"))
                .andExpect(jsonPath("$.days[30].availableStartCount").value(42));
    }

    /** Exercise the full server error dispatch and the same public error contract as MockMvc. */
    @ParameterizedTest
    @ValueSource(strings = {"9999-12-31", "2028-01-01", "+10000-01-01"})
    @WithMockUser(authorities = "ADMIN")
    void lastCalendarDayMustNotCauseAServerError(String date, @LocalServerPort int port) throws Exception {
        String message = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";
        mvc.perform(get("/admin/appointments/availability")
                        .param("offerId", Long.toString(offerId)).param("date", date))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(message));

        String path = "/appointments/availability?offerId=" + offerId + "&date=" + date.replace("+", "%2B");
        var uri = URI.create("http://127.0.0.1:" + port + path);
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(400);
            var error = json.readTree(response.body());
            assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
            assertThat(error.get("status").asString()).isEqualTo("BAD_REQUEST");
            assertThat(error.get("message").asString()).isEqualTo(message);
            assertThat(error.get("timestamp").asString()).isEqualTo("2026-01-16T13:00:00");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2028-01", "9999-12"})
    void rejectsMonthsOutsideTheHorizonBeforeReadingOffersOrSlots(String month) throws Exception {
        var measured = SqlStatementRecorder.measure(() -> mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", month))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Rezerwacja jest możliwa maksymalnie do 31.12.2027."))
                .andReturn());
        assertThat(measured.statements()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0,23,AVAILABLE", "15,22,LIMITED"})
    void saturdayStatusChangesWhenTheBufferReducesCapacityFromThreeToTwo(
            int buffer, int starts, String expectedStatus) throws Exception {
        jdbc.update("UPDATE offer SET duration_minutes=150,buffer_minutes=? WHERE id_offer=?", buffer, offerId);

        mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", "2026-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[14].status").value("PAST"))
                .andExpect(jsonPath("$.days[16].date").value("2026-01-17"))
                .andExpect(jsonPath("$.days[16].status").value(expectedStatus))
                .andExpect(jsonPath("$.days[16].availableStartCount").value(starts))
                .andExpect(jsonPath("$.days[17].status").value("CLOSED"))
                .andExpect(jsonPath("$.days[17].availableStartCount").value(0));
    }

    @Test
    void expandedMonthReturnsFirstDailyStartAndKeepsTheOldShapeWithoutFlag() throws Exception {
        var measured = SqlStatementRecorder.measure(() -> mvc.perform(get("/appointments/availability/monthly")
                        .param("offerId", Long.toString(offerId)).param("month", "2026-01").param("includeNext", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAvailability.searchedFrom").value("2026-01-16"))
                .andExpect(jsonPath("$.nextAvailability.searchedThrough").value("2026-04-15"))
                .andReturn());
        assertThat(measured.statements()).hasSize(2);
        var expanded = availability.monthlyAvailability(offerId, YearMonth.of(2026, 1), true);
        var next = expanded.nextAvailability().slot();
        assertThat(availability.availability(offerId, next.date()).slots().stream()
                .filter(slot -> slot.available()).findFirst().orElseThrow().time()).isEqualTo(next.time());
        assertThat(expanded.days()).isEqualTo(availability.monthlyAvailability(offerId, YearMonth.of(2026, 1)).days());
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "" + offerId).param("month", "2026-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextAvailability").doesNotHaveJsonPath());
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "" + offerId)
                        .param("month", "2026-02").param("includeNext", "true")).andExpect(status().isBadRequest());
    }

    @Test
    void expandedMonthFindsFebruaryThenReportsNoSlotForNinetyOccupiedDays() throws Exception {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (124,'2026-01-01','2026-01-16 09:00','Cut',20,'NOWE')
                """);
        fillDays("2026-01-16", 16);
        var month = YearMonth.of(2026, 1);
        var next = availability.monthlyAvailability(offerId, month, true).nextAvailability().slot();
        assertThat(next.date()).isEqualTo(LocalDate.of(2026, 2, 2));
        fillDays("2026-02-01", 72);
        assertThat(availability.monthlyAvailability(offerId, month, true).nextAvailability().slot().date())
                .isEqualTo(LocalDate.of(2026, 4, 14));
        fillDays("2026-04-14", 1);
        mvc.perform(get("/appointments/availability/monthly").param("offerId", Long.toString(offerId))
                        .param("month", "2026-01").param("includeNext", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAvailability.slot.date").value("2026-04-15"))
                .andExpect(jsonPath("$.nextAvailability.slot.time").value("09:00"));
        fillDays("2026-04-15", 1);
        assertThat(availability.availability(offerId, LocalDate.of(2026, 4, 16)).slots().getFirst().available()).isTrue();
        var start = LocalDate.of(2026, 1, 16).atStartOfDay();
        var end = start.plusDays(90);
        var metrics = new java.util.ArrayList<String>();
        for (int i = 0; i < 4; i++) {
            long begin = System.nanoTime();
            var measured = SqlStatementRecorder.measure(() -> availability.monthlyAvailability(offerId, month, true));
            long elapsed = Duration.ofNanos(System.nanoTime() - begin).toMillis();
            assertThat(measured.statements()).hasSize(2);
            assertThat(measured.result().nextAvailability().slot()).isNull();
            begin = System.nanoTime();
            var rows = jdbc.query("SELECT visit_date FROM appointment_slot WHERE visit_date >= ? AND visit_date < ?",
                    (rs, row) -> rs.getObject(1, java.time.LocalDateTime.class), start, end);
            long scan = Duration.ofNanos(System.nanoTime() - begin).toMillis();
            assertThat(rows).hasSize(90 * 288);
            metrics.add("rows=" + rows.size() + ", range_ms=" + scan + ", total_ms=" + elapsed);
        }
        System.out.println("Expanded availability, isolated MySQL: " + metrics);
        var plan = jdbc.queryForMap("EXPLAIN SELECT visit_date FROM appointment_slot WHERE visit_date >= ? AND visit_date < ?",
                start, end);
        assertThat(plan.get("key")).isEqualTo("uq_appointment_slot_visit_date");
        assertThat(plan.get("Extra").toString()).contains("Using index");
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "" + offerId)
                        .param("month", "2026-01").param("includeNext", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextAvailability.slot").hasJsonPath())
                .andExpect(jsonPath("$.nextAvailability.slot").isEmpty());
    }

    private void fillDays(String start, int count) {
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_order)
                WITH RECURSIVE days(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM days WHERE n+1 < ?),
                units(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM units WHERE n < 287)
                SELECT TIMESTAMPADD(MINUTE, units.n*5, TIMESTAMPADD(DAY,days.n,CAST(? AS DATETIME))),124
                FROM days CROSS JOIN units
                """, count, start);
    }
}
