package pl.barbershopproject.barbershop.appointment;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppointmentRangeMigrationTest {

    @Test
    void mysqlOwnerConstraintCompatibility() {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).load().migrate();
            assertThatThrownBy(() -> jdbc.update("INSERT INTO appointment_slot(visit_date) VALUES ('2030-01-01')"))
                    .isInstanceOfSatisfying(UncategorizedSQLException.class, error ->
                            assertThat(error.getSQLException().getErrorCode()).isEqualTo(3819));
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO appointment_slot(visit_date,id_order,id_guest_order) VALUES ('2030-01-01',1,1)
                    """)).hasMessageContaining("chk_slot_owner");
        }
    }
    @Test
    void preservesFiveMinuteStartsArchivesHistoryAndCascadesBothOwners() {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("15").load().migrate();
            jdbc.update("INSERT INTO user(firstname,lastname,email,password,role) VALUES ('A','B','cascade@example.test','hash','USER')");
            jdbc.update("""
                    INSERT INTO user_order(id_user,order_date,visit_date,booked_offer_name,booked_offer_price,
                      booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                    SELECT id_user,'2026-01-01','2030-01-15 10:05','Legacy',20,35,10,'NOWE' FROM user
                    """);
            jdbc.update("""
                    INSERT INTO guest_order(firstname,lastname,phonenumber,email,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('Guest','Test','123456789','guest@example.test','2026-01-01','2030-01-15 10:50','Guest',20,'NOWE'),
                           ('Guest','Test','123456789','guest@example.test','2026-01-01','2026-01-02 10:00','History',20,'ZREALIZOWANE')
                    """);
            jdbc.update("INSERT INTO appointment_slot(visit_date) SELECT visit_date FROM user_order UNION ALL SELECT visit_date FROM guest_order");
            long originalId = jdbc.queryForObject("SELECT id_appointment_slot FROM appointment_slot WHERE visit_date='2030-01-15 10:05'", Long.class);
            Flyway.configure().dataSource(source).target("16").load().migrate();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(15);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot_archive_v15", Integer.class)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT id_appointment_slot FROM appointment_slot WHERE visit_date='2030-01-15 10:05'", Long.class)).isEqualTo(originalId);
            assertThatThrownBy(() -> jdbc.update("INSERT INTO appointment_slot(visit_date,id_order) VALUES ('2030-01-15 12:00',99999)"))
                    .hasMessageContaining("fk_slot_order");
            // Simulate an interrupted V16 history write before any later migration runs.
            jdbc.update("DELETE FROM flyway_schema_history WHERE version='16'");
            Flyway.configure().dataSource(source).load().migrate();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(15);
            jdbc.update("DELETE FROM user");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(6);
            jdbc.update("DELETE FROM guest_order");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot_archive_v15", Integer.class)).isEqualTo(3);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"overlap", "orphan", "missing", "grid", "closed"})
    void conflictingMigrationsLeaveSourceIntactAndCanResume(String problem) {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("15").load().migrate();
            jdbc.update("""
                    INSERT INTO user_order(order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('2026-01-01','2030-01-15 10:00','Cut',20,'NOWE')
                    """);
            if (problem.equals("grid")) jdbc.update("UPDATE user_order SET visit_date='2030-01-15 10:01'");
            if (problem.equals("closed")) jdbc.update("UPDATE user_order SET visit_date='2030-01-13 10:00'");
            if (problem.equals("overlap")) jdbc.update("""
                    INSERT INTO guest_order(firstname,lastname,phonenumber,email,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('Guest','Test','123456789','guest@example.test','2026-01-01','2030-01-15 10:15','Cut',20,'NOWE')
                    """);
            jdbc.update("INSERT INTO appointment_slot(visit_date) SELECT visit_date FROM user_order UNION ALL SELECT visit_date FROM guest_order");
            if (problem.equals("orphan")) jdbc.update("INSERT INTO appointment_slot(visit_date) VALUES ('2030-01-15 12:00')");
            if (problem.equals("missing")) jdbc.update("DELETE FROM appointment_slot");
            int before = jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class);
            var flyway = Flyway.configure().dataSource(source).load();
            assertThatThrownBy(flyway::migrate).hasMessageContaining("V16");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='appointment_slot_archive_v15'", Integer.class)).isZero();
            jdbc.update("DELETE FROM guest_order");
            jdbc.update("UPDATE user_order SET visit_date='2030-01-15 10:00'");
            jdbc.update("DELETE FROM appointment_slot");
            jdbc.update("INSERT INTO appointment_slot(visit_date) SELECT visit_date FROM user_order");
            flyway.repair();
            flyway.migrate();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(6);
        }
    }

}
