package pl.barbershopproject.barbershop.appointment;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AppointmentCalendarIndexMigrationTest {
    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    private JdbcTemplate jdbc;
    private Flyway flyway;

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        jdbc = new JdbcTemplate(source);
        flyway = Flyway.configure().dataSource(source).load();
    }

    @Test
    void appliesAndValidatesAllMigrationsOnAnEmptyDatabase() {
        flyway.migrate();
        flyway.validate();

        assertCalendarIndexes();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_order", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM guest_order", Long.class)).isZero();
    }

    @Test
    void upgradesVersion16WithExistingAppointmentsAndPreservesConstraints() {
        Flyway.configure().dataSource(jdbc.getDataSource()).target("16").load().migrate();
        assertThat(leadingVisitDateIndexes()).isEmpty();
        jdbc.update("INSERT INTO offer(id_offer,kind,cost) VALUES (10,'Fixture service',40)");
        jdbc.update("""
                INSERT INTO `user` (id_user, firstname, lastname, email, password, role)
                VALUES (20, 'Jan', 'Test', 'calendar@example.test', 'fixture', 'USER')
                """);
        jdbc.update("""
                INSERT INTO user_order (id_order,id_user,id_offer,order_date,visit_date,booked_offer_name,
                    booked_offer_price,booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                VALUES (30,20,10,'2026-01-01','2030-01-14 09:00:00','Fixture service',40,35,10,'NOWE')
                """);
        jdbc.update("""
                INSERT INTO guest_order (id_guest_order,id_offer,firstname,lastname,phonenumber,email,order_date,
                    visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (40,10,'Ewa','Test','000000000','guest@example.test','2026-01-01',
                    '2030-01-14 10:00:00','Fixture service',40,'NOWE')
                """);
        jdbc.update("""
                INSERT INTO appointment_slot (visit_date,id_order,id_guest_order)
                VALUES ('2030-01-14 09:00:00',30,NULL), ('2030-01-14 10:00:00',NULL,40)
                """);
        var orders = jdbc.queryForList("SELECT * FROM user_order");
        var guests = jdbc.queryForList("SELECT * FROM guest_order");
        var slots = jdbc.queryForList("SELECT * FROM appointment_slot ORDER BY visit_date");
        var orderDdl = tableDdl("user_order");
        var guestDdl = tableDdl("guest_order");
        var slotDdl = tableDdl("appointment_slot");

        assertThat(flyway.migrate().migrationsExecuted).isOne();
        flyway.validate();

        assertCalendarIndexes();
        assertThat(jdbc.queryForList("SELECT * FROM user_order")).isEqualTo(orders);
        assertThat(jdbc.queryForList("SELECT * FROM guest_order")).isEqualTo(guests);
        assertThat(jdbc.queryForList("SELECT * FROM appointment_slot ORDER BY visit_date")).isEqualTo(slots);
        assertThat(tableDdl("user_order")).isEqualTo(orderDdl);
        assertThat(tableDdl("guest_order")).isEqualTo(guestDdl);
        assertThat(tableDdl("appointment_slot")).isEqualTo(slotDdl);

        assertThatThrownBy(() -> jdbc.update("UPDATE user_order SET booked_offer_buffer_minutes=35"))
                .hasMessageContaining("chk_user_order_buffer");
        assertThatThrownBy(() -> jdbc.update("UPDATE guest_order SET id_offer=999"))
                .hasMessageContaining("fk_guest_order_offer");
        jdbc.update("DELETE FROM `user` WHERE id_user=20");
        jdbc.update("DELETE FROM guest_order WHERE id_guest_order=40");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Long.class)).isZero();
    }

    private void assertCalendarIndexes() {
        assertThat(leadingVisitDateIndexes()).containsExactlyInAnyOrder(
                Map.of("table_name", "user_order", "index_name", "idx_user_order_visit_date", "index_type", "BTREE"),
                Map.of("table_name", "guest_order", "index_name", "idx_guest_order_visit_date", "index_type", "BTREE"));
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema=DATABASE()
                  AND index_name IN ('idx_user_order_visit_date','idx_guest_order_visit_date')
                """, Long.class)).isEqualTo(2);
    }

    private List<Map<String, Object>> leadingVisitDateIndexes() {
        return jdbc.queryForList("""
                SELECT table_name AS table_name, index_name AS index_name, index_type AS index_type
                FROM information_schema.statistics
                WHERE table_schema=DATABASE() AND table_name IN ('user_order','guest_order')
                  AND seq_in_index=1 AND column_name='visit_date' AND non_unique=1 AND is_visible='YES'
                """);
    }

    private List<String> tableDdl(String table) {
        return jdbc.queryForObject("SHOW CREATE TABLE " + table, (row, index) -> row.getString(2).lines()
                .filter(line -> !line.stripLeading().startsWith("KEY `idx_" + table + "_visit_date`"))
                .toList());
    }
}
