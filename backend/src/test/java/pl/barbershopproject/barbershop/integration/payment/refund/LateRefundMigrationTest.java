package pl.barbershopproject.barbershop.integration.payment.refund;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.containers.MySQLContainer;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncident;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncidentQuery;

import static org.assertj.core.api.Assertions.assertThat;

class LateRefundMigrationTest {

    @Test
    void upgradingV12PreservesTheHistoricalIncidentAndAnUnrelatedStandardRefund() {
        try (var mysql = new MySQLContainer<>("mysql:8.0")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("12").load().migrate();
            new ResourceDatabasePopulator(new ClassPathResource("sql/payment/checkout-session-propagation-setup.sql"))
                    .execute(source);
            var jdbc = JdbcClient.create(source);
            jdbc.sql("UPDATE guest_order SET order_status='ANULOWANE' WHERE id_guest_order=900001").update();
            jdbc.sql("""
                    UPDATE payment SET payment_status='WYGASLA',stripe_payment_intent_id='pi_old',paid_at=NOW()
                    WHERE id_payment=900001
                    """).update();
            jdbc.sql("""
                    INSERT INTO audit_logs (id, actor_email, action, entity_type, entity_id, details)
                    VALUES (42, 'SYSTEM','PAYMENT_CAPTURE_REQUIRES_REVIEW','GUEST_ORDER','900001',
                      '{"paymentId":900001,"paymentIntentId":"pi_old","previousPaymentStatus":"WYGASLA",
                        "orderStatus":"ANULOWANE","amount":120.00,"currency":"PLN"}')
                    """).update();
            jdbc.sql("""
                    INSERT INTO guest_order (id_guest_order, firstname, lastname, phonenumber, email,
                      booked_offer_name, booked_offer_price, order_date, visit_date, order_status)
                    SELECT 900002, firstname, lastname, phonenumber, email, booked_offer_name, booked_offer_price,
                      order_date, DATE_ADD(visit_date, INTERVAL 1 DAY), 'ANULOWANE' FROM guest_order WHERE id_guest_order=900001
                    """).update();
            jdbc.sql("""
                    INSERT INTO payment (id_payment,id_guest_order,payment_method,payment_status,amount,currency,created_at)
                    VALUES (900002,900002,'KARTA_ONLINE','ZWROCONA',120,'PLN',NOW())
                    """).update();
            jdbc.sql("""
                    INSERT INTO payment_refund (id_payment,stripe_refund_id,idempotency_key,amount,currency,refund_status,requested_at)
                    VALUES (900002,'re_standard','original-key',120,'PLN','SUCCEEDED',NOW())
                    """).update();

            var upgrade = Flyway.configure().dataSource(source).target("13").load();
            assertThat(upgrade.migrate().migrationsExecuted).isOne();
            upgrade.validate();
            var incident = new LatePaymentIncidentQuery(jdbc).get(42);
            assertThat(incident.handlingStatus()).isEqualTo(LatePaymentIncident.HandlingStatus.AWAITING_DECISION);
            assertThat(incident.paymentId()).isEqualTo(900001L);
            assertThat(incident.refundId()).isNull();
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM payment_refund WHERE id_payment=900002 AND idempotency_key='original-key'
                    AND stripe_refund_id='re_standard' AND refund_status='SUCCEEDED' AND late_capture_id IS NULL
                    """).query(Long.class).single()).isOne();
        }
    }
}
