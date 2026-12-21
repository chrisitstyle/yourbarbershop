package pl.barbershopproject.barbershop.offer;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OfferTimeMigrationTest {
    @TempDir
    Path scripts;

    @Test
    void versionedMigrationsAloneCreateAnEmptyCatalogue() {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();

            for (String table : new String[]{"offer", "user_order", "guest_order", "appointment_slot", "payment"}) {
                assertThat(count(jdbc, table)).as(table).isZero();
            }
            assertThat(count(jdbc, "flyway_schema_history WHERE version IS NULL")).isZero();
        }
    }

    @Test
    void freshDevAndChangedChecksumsPreserveManualChanges() throws IOException {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            var flyway = devFlyway(source);
            copyScripts("");
            flyway.migrate();
            verifyDemo(jdbc);
            jdbc.update("UPDATE offer SET duration_minutes=25 WHERE kind='dreadlocks'");
            jdbc.update("INSERT INTO appointment_slot(visit_date) VALUES ('2030-01-01 11:00')");
            jdbc.update("""
                    INSERT INTO user_order(order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('2029-01-01','2030-01-01 11:00','Private',20,'NOWE')
                    """);
            copyScripts("-- changed checksum");
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(count(jdbc, "appointment_slot")).isEqualTo(40);
            assertThat(count(jdbc, "payment")).isEqualTo(42);
            assertThat(count(jdbc, "user_order")).isEqualTo(28);
            assertThat(count(jdbc, "offer WHERE duration_minutes=25 AND kind='dreadlocks'")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=120")).isPositive();
            assertThatThrownBy(() -> jdbc.update("UPDATE offer SET duration_minutes=6"))
                    .isInstanceOfSatisfying(UncategorizedSQLException.class, failure -> {
                        assertThat(failure.getSQLException().getErrorCode()).isEqualTo(3819);
                        assertThat(failure).hasMessageContaining("chk_offer_duration");
                    });
            assertThatThrownBy(() -> jdbc.update("UPDATE guest_order SET booked_offer_buffer_minutes=35"))
                    .isInstanceOfSatisfying(UncategorizedSQLException.class, failure -> {
                        assertThat(failure.getSQLException().getErrorCode()).isEqualTo(3819);
                        assertThat(failure).hasMessageContaining("chk_guest_order_buffer");
                    });
        }
    }

    @Test
    void upgradeLegacyDemo() throws IOException {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            Files.writeString(scripts.resolve("R__sample_data.sql"), """
                    INSERT INTO offer(kind,cost) VALUES ('Golenie głowy brzytwą',55);
                    INSERT INTO guest_order(firstname,lastname,phonenumber,email,id_offer,booked_offer_name,
                        booked_offer_price,order_date,visit_date,order_status) VALUES
                    ('Scarlett', 'Lopez', '555-0110', 'scar.l@example.com', 1, 'Golenie głowy brzytwą', 55.00, '2026-04-19 20:00:00', '2026-04-29 08:00:00', 'NOWE');
                    INSERT INTO appointment_slot(visit_date) VALUES ('2026-04-29 08:00:00');
                    """);
            Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                    .target("14").load().migrate();
            jdbc.update("""
                    INSERT INTO user_order(order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('2026-01-01','2026-01-02','Unknown',20,'NOWE'),
                           ('2026-01-01','2026-01-03','dreadlocks',25.50,'ANULOWANE')
                    """);
            jdbc.update("INSERT INTO appointment_slot(visit_date) VALUES ('2026-01-02')");
            // The old repeatable has the same checksum. Only the V15 DDL runs here.
            assertThat(devFlyway(source).migrate().migrationsExecuted).isOne();
            assertThat(count(jdbc, "offer WHERE duration_minutes=30 AND buffer_minutes=0")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isEqualTo(2);
            assertThat(count(jdbc, "guest_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isOne();

            copyScripts("");
            devFlyway(source).migrate();
            assertThat(count(jdbc, "offer WHERE duration_minutes=35 AND buffer_minutes=10")).isOne();
            assertThat(count(jdbc, "guest_order WHERE visit_date='2026-04-29 09:00:00' " +
                    "AND booked_offer_duration_minutes=35 AND booked_offer_buffer_minutes=10")).isOne();
            assertThat(count(jdbc, "appointment_slot WHERE visit_date='2026-04-29 09:00:00'")).isOne();
            assertThat(count(jdbc, "appointment_slot WHERE visit_date='2026-01-02'")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=120 AND booked_offer_buffer_minutes=15")).isOne();
            assertThat(count(jdbc, "payment")).isOne();
            assertThat(count(jdbc, "payment WHERE amount=55 AND id_guest_order=1")).isOne();
        }
    }

    private Flyway devFlyway(DriverManagerDataSource source) {
        return Flyway.configure().dataSource(source)
                .locations("classpath:db/migration", "filesystem:" + scripts).load();
    }

    private void copyScripts(String suffix) throws IOException {
        for (String file : new String[]{"R__sample_data.sql", "R__sample_payments.sql"}) {
            var resource = new ClassPathResource("db/dev-migration/" + file);
            Files.writeString(scripts.resolve(file), resource.getContentAsString(StandardCharsets.UTF_8) + "\n" + suffix);
        }
    }

    private static int count(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static void verifyDemo(JdbcTemplate jdbc) {
        assertThat(count(jdbc, "offer")).isEqualTo(16);
        assertThat(count(jdbc, "user")).isEqualTo(17);
        assertThat(count(jdbc, "user_order")).isEqualTo(27);
        assertThat(count(jdbc, "guest_order")).isEqualTo(15);
        assertThat(count(jdbc, "appointment_slot")).isEqualTo(39);
        assertThat(count(jdbc, "dev_sample_order")).isEqualTo(42);
        assertThat(count(jdbc, "payment")).isEqualTo(42);
        assertThat(count(jdbc, "payment WHERE payment_method='GOTOWKA' AND payment_status='NIE_WYMAGANA'")).isEqualTo(42);
        Integer invalid = jdbc.queryForObject("""
                WITH visits AS (
                    SELECT visit_date, booked_offer_duration_minutes + booked_offer_buffer_minutes busy
                    FROM user_order WHERE order_status <> 'ANULOWANE'
                    UNION ALL
                    SELECT visit_date, booked_offer_duration_minutes + booked_offer_buffer_minutes
                    FROM guest_order WHERE order_status <> 'ANULOWANE'
                ), ranges_checked AS (
                    SELECT visit_date, TIMESTAMPADD(MINUTE,busy,visit_date) finish,
                        LEAD(visit_date) OVER (ORDER BY visit_date) next_visit FROM visits
                )
                SELECT COUNT(*) FROM ranges_checked r LEFT JOIN appointment_slot s ON s.visit_date=r.visit_date
                WHERE s.visit_date IS NULL OR finish > next_visit OR WEEKDAY(r.visit_date)=6
                    OR TIME(r.visit_date) < IF(WEEKDAY(r.visit_date)=5,'10:00:00','09:00:00')
                    OR TIME(finish) > IF(WEEKDAY(r.visit_date)=5,'18:00:00','20:00:00')
                """, Integer.class);
        assertThat(invalid).isZero();
    }
}
