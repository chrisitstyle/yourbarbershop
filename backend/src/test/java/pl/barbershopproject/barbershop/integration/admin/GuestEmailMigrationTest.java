package pl.barbershopproject.barbershop.integration.admin;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

/** Verifies upgrades of populated schemas against MySQL, including nullable historical addresses. */
class GuestEmailMigrationTest {

    @Test
    void upgradesV17AndKeepsExistingGuestEmailAndBookings() {
        try (MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            DriverManagerDataSource source = new DriverManagerDataSource(
                    mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("17").load().migrate();
            JdbcClient jdbc = JdbcClient.create(source);

            jdbc.sql("""
                    INSERT INTO guest_order (id_guest_order, firstname, lastname, phonenumber, email, order_date,
                        visit_date, booked_offer_name, booked_offer_price, order_status)
                    VALUES (42,'Jan','Test','500600700','jan@example.com','2026-01-01','2026-01-20 09:00:00','Cut',50,'NOWE')
                    """).update();
            jdbc.sql("INSERT INTO appointment_slot(visit_date,id_guest_order) VALUES ('2026-01-20 09:00:00',42)").update();

            Flyway flyway = Flyway.configure().dataSource(source).target("18").load();
            assertThat(flyway.migrate().migrationsExecuted).isOne();
            flyway.validate();
            Flyway versioned = Flyway.configure().dataSource(source).target("19").load();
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

            verifyEmailExpansion(jdbc, source);
        }
    }

    private void verifyEmailExpansion(JdbcClient jdbc, DriverManagerDataSource source) {
        jdbc.sql("""
                INSERT INTO `user` (firstname, lastname, email, password, role)
                VALUES ('Test', 'Legacy', 'legacy-invalid', 'unused', 'USER'),
                       ('Test', 'Long', ?, 'unused', 'USER')
                """).param(email(200)).update();
        jdbc.sql("INSERT INTO audit_logs(actor_email, action, entity_type) VALUES (?, 'TEST', 'USER')")
                .param(email(255)).update();

        List<Map<String, Object>> metadata = emailMetadata(jdbc);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'email'
                  AND index_name = 'idx_user_email' AND non_unique = 0 AND sub_part IS NULL
                """).query(Long.class).single()).isOne();

        Flyway migration = Flyway.configure().dataSource(source).target("20").load();
        assertThat(migration.migrate().migrationsExecuted).isOne();
        migration.validate();

        assertThat(emailMetadata(jdbc)).hasSize(3).isEqualTo(metadata);
        assertThat(jdbc.sql("""
                SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name IN ('user', 'guest_order') AND column_name = 'email'
                """).query(Long.class).list()).containsExactly(254L, 254L);
        assertThat(jdbc.sql("SELECT email FROM `user`").query(String.class).list())
                .containsExactlyInAnyOrder("legacy-invalid", email(200));
        assertThat(jdbc.sql("SELECT actor_email FROM audit_logs").query(String.class).single()).isEqualTo(email(255));
        assertThat(jdbc.sql("SELECT email FROM guest_order ORDER BY id_guest_order").query(String.class).list())
                .containsExactly("jan@example.com", null);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM appointment_slot WHERE id_guest_order=42")
                .query(Long.class).single()).isOne();

        assertThat(jdbc.sql("SELECT @@innodb_page_size").query(Integer.class).single()).isEqualTo(16384);
        assertThat(jdbc.sql("""
                SELECT ROW_FORMAT FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'user'
                """).query(String.class).single()).isEqualToIgnoringCase("Dynamic");
    }

    /** Compare storage attributes and full index definitions independently of the expanded lengths. */
    private List<Map<String, Object>> emailMetadata(JdbcClient jdbc) {
        return jdbc.sql("""
                SELECT c.table_name, c.is_nullable, c.column_default, c.character_set_name, c.collation_name,
                       s.index_name, s.non_unique, s.sub_part, s.seq_in_index, s.index_type
                FROM information_schema.columns c
                LEFT JOIN information_schema.statistics s
                    ON s.table_schema = c.table_schema AND s.table_name = c.table_name AND s.column_name = c.column_name
                WHERE c.table_schema = DATABASE() AND c.column_name IN ('email', 'actor_email')
                ORDER BY c.table_name
                """).query().listOfRows();
    }
}
