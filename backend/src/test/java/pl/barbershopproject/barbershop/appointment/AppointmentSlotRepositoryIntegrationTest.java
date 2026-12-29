package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks half-open ranges and owner isolation against the nullable order keys in MySQL. */
class AppointmentSlotRepositoryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AppointmentSlotRepository appointmentSlotRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void createRegisteredOrder() {
        jdbc.update("""
                INSERT INTO user_order (id_order, order_date, visit_date, booked_offer_name, booked_offer_price, order_status)
                VALUES (123, '2026-01-01', '2026-04-20 12:00', 'Cut', 20, 'NOWE')
                """);
    }

    @Test
    void occupiedStartsBetweenIncludesOnlyUnitsInTheHalfOpenRange() {
        var start = LocalDateTime.of(2026, 4, 20, 12, 0);
        LocalDateTime end = start.plusMinutes(10);

        assertThat(appointmentSlotRepository.occupiedStartsBetween(start, end)).isEmpty();

        for (int offset : new int[]{-5, 0, 5, 10}) {
            insertUnit(start.plusMinutes(offset), 123L, null);
        }

        assertThat(appointmentSlotRepository.occupiedStartsBetween(start, end))
                .containsExactlyInAnyOrder(start, start.plusMinutes(5));
    }

    @ParameterizedTest
    @CsvSource({"123,", ",123"})
    void excludesOnlyTheMatchingOrderTypeAndIdWithinTheHalfOpenRange(Long orderId, Long guestOrderId) {
        var from = LocalDateTime.of(2026, 4, 20, 12, 0);
        LocalDateTime to = from.plusMinutes(30);

        jdbc.update("""
                INSERT INTO user_order (id_order, order_date, visit_date, booked_offer_name, booked_offer_price, order_status)
                VALUES (124, '2026-01-01', '2026-04-20 13:00', 'Cut', 20, 'NOWE')
                """);

        jdbc.update("""
                INSERT INTO guest_order (id_guest_order, firstname, lastname, phonenumber, order_date, visit_date,
                                         booked_offer_name, booked_offer_price, order_status)
                VALUES (123, 'Jan', 'Kowal', '500600700', '2026-01-01', '2026-04-20 12:00', 'Cut', 20, 'NOWE'),
                       (124, 'Anna', 'Kowal', '500600701', '2026-01-01', '2026-04-20 14:00', 'Cut', 20, 'NOWE')
                """);

        assertThat(appointmentSlotRepository.occupiedStartsBetweenExcludingOwner(from, to, orderId, guestOrderId))
                .isEmpty();

        insertUnit(from.plusMinutes(5), orderId, guestOrderId);
        insertUnit(from.plusMinutes(15), orderId, guestOrderId);

        assertThat(appointmentSlotRepository.occupiedStartsBetweenExcludingOwner(from, to, orderId, guestOrderId))
                .isEmpty();

        // Swapping the keys gives the other order type with the same numeric ID, even between own units.
        insertUnit(from.minusMinutes(5), 124L, null);
        insertUnit(from, guestOrderId, orderId);
        insertUnit(from.plusMinutes(10), guestOrderId, orderId);
        insertUnit(from.plusMinutes(20), 124L, null);
        insertUnit(from.plusMinutes(25), null, 124L);
        insertUnit(to, null, 124L);
        insertUnit(to.plusMinutes(5), 124L, null);

        assertThat(appointmentSlotRepository.occupiedStartsBetweenExcludingOwner(from, to, orderId, guestOrderId))
                .containsExactlyInAnyOrder(from, from.plusMinutes(10), from.plusMinutes(20), from.plusMinutes(25));
    }

    private void insertUnit(LocalDateTime start, Long orderId, Long guestOrderId) {
        jdbc.update("INSERT INTO appointment_slot (visit_date, id_order, id_guest_order) VALUES (?, ?, ?)",
                start, orderId, guestOrderId);
    }
}
