package pl.barbershopproject.barbershop.offer;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
            jdbc.update("""
                    INSERT INTO user_order(order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                    VALUES ('2029-01-01','2030-01-01 11:00','Private',20,'NOWE')
                    """);
            jdbc.update("INSERT INTO appointment_slot(visit_date,id_order) SELECT visit_date,id_order FROM user_order WHERE booked_offer_name='Private'");
            int total = count(jdbc, "appointment_slot");
            copyScripts("-- changed checksum");
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(count(jdbc, "appointment_slot")).isEqualTo(total);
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
            assertThat(Flyway.configure().dataSource(source)
                    .locations("classpath:db/migration", "filesystem:" + scripts).target("15")
                    .load().migrate().migrationsExecuted).isOne();
            assertThat(count(jdbc, "offer WHERE duration_minutes=30 AND buffer_minutes=0")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isEqualTo(2);
            assertThat(count(jdbc, "guest_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isOne();

            copyScripts("");
            devFlyway(source).migrate();
            assertThat(count(jdbc, "offer WHERE duration_minutes=35 AND buffer_minutes=10")).isOne();
            assertThat(count(jdbc, "guest_order WHERE visit_date='2026-04-29 09:00:00' " +
                    "AND booked_offer_duration_minutes=35 AND booked_offer_buffer_minutes=10")).isOne();
            assertThat(count(jdbc, "appointment_slot WHERE visit_date='2026-04-29 09:00:00'")).isOne();
            assertThat(count(jdbc, "appointment_slot_archive_v15 WHERE visit_date='2026-01-02'")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=30 AND booked_offer_buffer_minutes=0")).isOne();
            assertThat(count(jdbc, "user_order WHERE booked_offer_duration_minutes=120 AND booked_offer_buffer_minutes=15")).isOne();
            assertThat(count(jdbc, "payment")).isOne();
            assertThat(count(jdbc, "payment WHERE amount=55 AND id_guest_order=1")).isOne();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fullOriginalV14SeedUpgradesDirectlyOrThroughStageOne(boolean throughStageOne) throws IOException {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            legacyScripts("v14");
            Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                    .target("14").load().migrate();
            assertThat(count(jdbc, "user_order")).isEqualTo(27);
            assertThat(count(jdbc, "guest_order")).isEqualTo(15);
            if (throughStageOne) {
                legacyScripts("v15");
                Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                        .target("15").load().migrate();
            }
            copyScripts("");
            devFlyway(source).migrate();
            verifyDemo(jdbc);
            var ownerIds = jdbc.queryForList("SELECT id_order FROM user_order ORDER BY id_order", Long.class);
            copyScripts("-- checksum changed after full upgrade");
            devFlyway(source).migrate();
            verifyDemo(jdbc);
            assertThat(jdbc.queryForList("SELECT id_order FROM user_order ORDER BY id_order", Long.class)).isEqualTo(ownerIds);
        }
    }

    @Test
    void ambiguousLegacyExamplesStopBeforeChangingSlots() throws IOException {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            legacyScripts("v14");
            Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                    .target("14").load().migrate();
            jdbc.update("""
                    INSERT INTO guest_order(firstname,lastname,phonenumber,email,id_offer,booked_offer_name,
                      booked_offer_price,order_date,visit_date,order_status)
                    SELECT firstname,lastname,phonenumber,email,id_offer,booked_offer_name,booked_offer_price,
                      order_date,visit_date,order_status FROM guest_order WHERE id_guest_order=1
                    """);
            var before = jdbc.queryForList("SELECT visit_date FROM appointment_slot ORDER BY visit_date");
            copyScripts("");
            assertThatThrownBy(() -> devFlyway(source).migrate()).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
            assertThat(jdbc.queryForList("SELECT visit_date FROM appointment_slot ORDER BY visit_date")).isEqualTo(before);
            assertThat(count(jdbc, "guest_order")).isEqualTo(16);
            assertThat(count(jdbc, "payment")).isEqualTo(42);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void migrationPreservesEditedOrdersAndExternalOrdersPaymentsAndAssociations(boolean throughStageOne) throws IOException {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);
            legacyScripts("v14");
            Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                    .target("14").load().migrate();
            if (throughStageOne) legacyScripts("v15");
            Flyway.configure().dataSource(source).locations("classpath:db/migration", "filesystem:" + scripts)
                    .target("15").load().migrate();
            jdbc.update("DELETE FROM appointment_slot WHERE visit_date IN (SELECT visit_date FROM user_order WHERE id_order=1)");
            jdbc.update("DELETE FROM appointment_slot WHERE visit_date IN (SELECT visit_date FROM guest_order WHERE id_guest_order=1)");
            jdbc.update("""
                    UPDATE user_order SET visit_date='2030-01-15 10:05',booked_offer_name='Manually edited service',
                      booked_offer_price=123.45,booked_offer_duration_minutes=35,booked_offer_buffer_minutes=10 WHERE id_order=1
                    """);
            jdbc.update("""
                    UPDATE guest_order SET visit_date='2030-01-16 11:10',phonenumber='999888777',
                      booked_offer_name='Edited guest service',booked_offer_price=77.75,
                      booked_offer_duration_minutes=25,booked_offer_buffer_minutes=5 WHERE id_guest_order=1
                    """);
            jdbc.update("UPDATE payment SET amount=123.45 WHERE id_order=1");
            jdbc.update("UPDATE payment SET amount=77.75 WHERE id_guest_order=1");
            jdbc.update("INSERT INTO offer(id_offer,kind,cost,duration_minutes,buffer_minutes) VALUES (901,'Private catalogue',65,25,5)");
            jdbc.update("""
                    INSERT INTO user_order(id_order,id_user,id_offer,order_date,visit_date,booked_offer_name,
                      booked_offer_price,booked_offer_duration_minutes,booked_offer_buffer_minutes,order_status)
                    VALUES (901,1,901,'2029-01-01','2030-01-17 12:00','Private snapshot',65,25,5,'NOWE'),
                           (903,1,901,'2029-01-01','2030-01-19 12:00','No seed payment',65,25,5,'ANULOWANE')
                    """);
            jdbc.update("""
                    INSERT INTO guest_order(id_guest_order,firstname,lastname,email,phonenumber,id_offer,
                      order_date,visit_date,booked_offer_name,booked_offer_price,booked_offer_duration_minutes,
                      booked_offer_buffer_minutes,order_status)
                    VALUES (902,'Private','Guest','private@example.test','123456789',901,
                      '2029-01-01','2030-01-18 12:00','Private guest snapshot',65,25,5,'NOWE')
                    """);
            jdbc.update("""
                    INSERT INTO payment(id_order,payment_method,payment_status,stripe_checkout_session_id,
                      stripe_payment_intent_id,amount,currency,created_at,paid_at)
                    VALUES (901,'KARTA_ONLINE','OPLACONA','cs_test_private','pi_test_private',65,'PLN','2029-01-01','2029-01-01')
                    """);
            jdbc.update("""
                    INSERT INTO payment(id_guest_order,payment_method,payment_status,amount,currency,created_at)
                    VALUES (902,'KARTA_NA_MIEJSCU','NIE_WYMAGANA',65,'PLN','2029-01-01')
                    """);
            jdbc.update("""
                    INSERT INTO appointment_slot(visit_date)
                    SELECT visit_date FROM user_order WHERE id_order IN (1,901)
                    UNION ALL SELECT visit_date FROM guest_order WHERE id_guest_order IN (1,902)
                    """);
            String registered = "SELECT * FROM user_order WHERE id_order IN (1,901,903) ORDER BY id_order";
            String guests = "SELECT * FROM guest_order WHERE id_guest_order IN (1,902) ORDER BY id_guest_order";
            String payments = "SELECT * FROM payment ORDER BY id_payment";
            var ordersBefore = jdbc.queryForList(registered);
            var guestsBefore = jdbc.queryForList(guests);
            var paymentsBefore = jdbc.queryForList(payments);
            var offersBefore = jdbc.queryForList("SELECT * FROM offer WHERE id_offer=901");
            int oldSlotCount=count(jdbc, "appointment_slot");
            // Unedited legacy demo starts are deliberately corrected by the DEV callback.
            // These four edited/private future starts must survive with their original IDs.
            var oldSlots = jdbc.queryForList("SELECT * FROM appointment_slot WHERE visit_date >= '2030-01-01' ORDER BY id_appointment_slot");
            for (int repeat=0; repeat<2; repeat++) {
                copyScripts("-- preserve edited and external records " + repeat);
                devFlyway(source).migrate();
                assertThat(jdbc.queryForList(registered)).containsExactlyElementsOf(ordersBefore);
                assertThat(jdbc.queryForList(guests)).containsExactlyElementsOf(guestsBefore);
                assertThat(jdbc.queryForList(payments)).containsExactlyElementsOf(paymentsBefore);
                assertThat(jdbc.queryForList("SELECT * FROM offer WHERE id_offer=901")).containsExactlyElementsOf(offersBefore);
                assertThat(jdbc.queryForList("SELECT * FROM appointment_slot_archive_v15 WHERE visit_date >= '2030-01-01' ORDER BY id_appointment_slot"))
                        .containsExactlyElementsOf(oldSlots);
                assertThat(count(jdbc, "appointment_slot_archive_v15")).isEqualTo(oldSlotCount);
                assertThat(count(jdbc, "user_order")).isEqualTo(29);
                assertThat(count(jdbc, "guest_order")).isEqualTo(16);
                assertThat(count(jdbc, "payment WHERE id_order=903")).isZero();
                for (String owner : new String[]{"id_order=1", "id_order=901", "id_guest_order=1", "id_guest_order=902"}) {
                    var original = owner.startsWith("id_order=") ? ordersBefore : guestsBefore;
                    long id=Long.parseLong(owner.split("=")[1]);
                    String idColumn=owner.split("=")[0];
                    var row=original.stream().filter(r -> ((Number)r.get(idColumn)).longValue()==id).findFirst().orElseThrow();
                    var start=java.time.LocalDateTime.parse(row.get("visit_date").toString().replace(' ','T'));
                    int busy=((Number)row.get("booked_offer_duration_minutes")).intValue()
                            + ((Number)row.get("booked_offer_buffer_minutes")).intValue();
                    var expected=new java.util.ArrayList<java.time.LocalDateTime>();
                    for (int n=0;n<busy;n+=5) expected.add(start.plusMinutes(n));
                    assertThat(jdbc.queryForList("SELECT visit_date FROM appointment_slot WHERE " + owner + " ORDER BY visit_date",
                            java.time.LocalDateTime.class)).containsExactlyElementsOf(expected);
                }
                assertThat(count(jdbc, "appointment_slot WHERE id_order=903")).isZero();
            }
        }
    }

    private void legacyScripts(String version) throws IOException {
        for (String name : new String[]{"sample", "payments"}) {
            String target = name.equals("sample") ? "R__sample_data.sql" : "R__sample_payments.sql";
            Files.writeString(scripts.resolve(target), new ClassPathResource("sql/appointment-legacy/" + version + "-" + name + ".sql")
                    .getContentAsString(StandardCharsets.UTF_8));
        }
    }

    private Flyway devFlyway(DriverManagerDataSource source) {
        return Flyway.configure().dataSource(source)
                .locations("classpath:db/migration", "filesystem:" + scripts)
                .callbacks(new pl.barbershopproject.barbershop.appointment.DevAppointmentMigrationCallback()).load();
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
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT id_order) + COUNT(DISTINCT id_guest_order) FROM appointment_slot", Integer.class)).isEqualTo(39);
        assertThat(count(jdbc, "appointment_slot")).isEqualTo(jdbc.queryForObject("""
                SELECT (SELECT SUM(booked_offer_duration_minutes + booked_offer_buffer_minutes) FROM user_order WHERE order_status <> 'ANULOWANE') DIV 5
                     + (SELECT SUM(booked_offer_duration_minutes + booked_offer_buffer_minutes) FROM guest_order WHERE order_status <> 'ANULOWANE') DIV 5
                """, Integer.class));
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
