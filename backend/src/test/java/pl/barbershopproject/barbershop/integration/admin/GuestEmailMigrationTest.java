package pl.barbershopproject.barbershop.integration.admin;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class GuestEmailMigrationTest {

    @Test
    void upgradesV17AndKeepsExistingGuestEmailAndBookings() {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("17").load().migrate();
            var jdbc = JdbcClient.create(source);
            jdbc.sql("""
                    INSERT INTO guest_order (id_guest_order, firstname, lastname, phonenumber, email, order_date,
                        visit_date, booked_offer_name, booked_offer_price, order_status)
                    VALUES (42,'Jan','Test','500600700','jan@example.com','2026-01-01','2026-01-20 09:00:00','Cut',50,'NOWE')
                    """).update();
            jdbc.sql("INSERT INTO appointment_slot(visit_date,id_guest_order) VALUES ('2026-01-20 09:00:00',42)").update();

            var flyway = Flyway.configure().dataSource(source).target("18").load();
            assertThat(flyway.migrate().migrationsExecuted).isOne();
            flyway.validate();
            var versioned = Flyway.configure().dataSource(source).target("19").load();
            assertThat(versioned.migrate().migrationsExecuted).isOne();
            versioned.validate();
            assertThat(jdbc.sql("SELECT version FROM guest_order WHERE id_guest_order=42").query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT email FROM guest_order WHERE id_guest_order=42").query(String.class).single())
                    .isEqualTo("jan@example.com");
            jdbc.sql("""
                    INSERT INTO guest_order (id_guest_order, firstname, lastname, phonenumber, email, order_date,
                        visit_date, booked_offer_name, booked_offer_price, order_status)
                    VALUES (43,'Ada','Test','500600701',NULL,'2026-01-01','2026-01-20 10:00:00','Cut',50,'NOWE')
                    """).update();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM guest_order WHERE id_guest_order=43 AND email IS NULL")
                    .query(Long.class).single()).isOne();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM appointment_slot WHERE id_guest_order=42")
                    .query(Long.class).single()).isOne();
        }
    }
}
