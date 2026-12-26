package pl.barbershopproject.barbershop.integration.appointment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.MonthlyAppointmentAvailability.Status;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;
import pl.barbershopproject.barbershop.offer.OfferRepository;

import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MonthlyAppointmentAvailabilityIntegrationTest extends BaseIntegrationTest {
    @Autowired private AppointmentAvailabilityService availability;
    @Autowired private OfferRepository offers;
    @Autowired private JdbcTemplate jdbc;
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
                        .param("offerId", Long.toString(offerId)).param("month", "2030-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.days.length()").value(31))
                .andExpect(jsonPath("$.timeZone").value("Europe/Warsaw"))
                .andExpect(jsonPath("$.days[0].slots").doesNotExist())
                .andExpect(jsonPath("$.bufferMinutes").doesNotExist()).andReturn());
        assertThat(measured.statements()).hasSize(2);
        for (String invalid : new String[]{"2025-12", "bad", "2026-13", "0000-01"}) {
            mvc.perform(get("/appointments/availability/monthly").param("offerId", "" + offerId)
                    .param("month", invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "0").param("month", "2030-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/appointments/availability/monthly").param("offerId", "9223372036854775807").param("month", "2030-01"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/appointments/availability/monthly/other")).andExpect(status().isUnauthorized());
    }

    @Test
    void overlappingStartsAreNotIndependentAppointmentsAndBusyMonthStillUsesTwoReads() throws Exception {
        jdbc.update("UPDATE offer SET duration_minutes=180,buffer_minutes=30 WHERE id_offer=?", offerId);
        var limited = availability.monthlyAvailability(offerId, YearMonth.of(2030, 1)).days().get(11);
        assertThat(limited.availableStartCount()).isEqualTo(19);
        assertThat(limited.status()).isEqualTo(Status.LIMITED);
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (123,'2029-01-01','2030-01-15 09:00','Cut',20,'NOWE')
                """);
        jdbc.update("""
                INSERT INTO appointment_slot(visit_date,id_order)
                WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM offsets WHERE n < 30)
                SELECT TIMESTAMPADD(HOUR,h,TIMESTAMPADD(DAY,n,'2030-01-01 00:00:00')),123 FROM offsets
                CROSS JOIN (SELECT 10 h UNION ALL SELECT 13 UNION ALL SELECT 16 UNION ALL SELECT 19) busy
                """);
        var measured = SqlStatementRecorder.measure(() -> availability.monthlyAvailability(offerId, YearMonth.of(2030, 1)));
        assertThat(measured.statements()).hasSize(2);
        assertThat(measured.result().days().get(14).status()).isEqualTo(Status.FULL);
        assertThat(measured.result().days()).noneMatch(day -> day.availableStartCount() > 0);
        jdbc.update("DELETE FROM appointment_slot WHERE id_order=123");
        assertThat(availability.monthlyAvailability(offerId, YearMonth.of(2030, 1)).days().get(11).status())
                .isEqualTo(Status.LIMITED);
    }
}
