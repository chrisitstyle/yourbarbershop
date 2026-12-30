package pl.barbershopproject.barbershop.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.order.OrderCreationTransaction;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.createPasswordResetToken;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.sha256Hex;

/** Runs outside a test transaction so assertions observe committed MySQL state. */
class UserDeletionIntegrityIntegrationTest extends BaseIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private TransactionTemplate transactions;
    @Autowired private OrderCreationTransaction orderCreation;
    @Autowired private UserRepository users;
    private MockMvc mvc;
    private long adminId;
    private long customerId;
    private long offerId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        adminId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email = 'admin@test.com'", Long.class);
        customerId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email = 'johndoe@example.com'", Long.class);
        offerId = jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind = 'dreadlocks'", Long.class);
    }

    @Test
    void deletesAccountWithoutOrdersAndRevokesItsRefreshToken() throws Exception {
        jdbc.update("""
                INSERT INTO refresh_token (token_hash, id_user, expires_at)
                VALUES (REPEAT('a', 64), ?, NOW() + INTERVAL 1 DAY)
                """, customerId);

        mvc.perform(delete("/users/{id}", customerId).with(admin())).andExpect(status().isNoContent());

        assertThat(customerExists()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE id_user = ?",
                Long.class, customerId)).isZero();
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void refusesDeletionForEveryOrderStatus(OrderStatus orderStatus) throws Exception {
        bookAppointment();
        jdbc.update("UPDATE user_order SET order_status = ? WHERE id_user = ?", orderStatus.name(), customerId);
        if (orderStatus == OrderStatus.ANULOWANE) {
            releaseSlots();
        }
        assertHistoryProtected(orderStatus == OrderStatus.ANULOWANE ? 1 : 6);
    }

    @Test
    void refusesToDeleteCustomerWithoutLosingPaidAppointment() throws Exception {
        bookAppointment();
        jdbc.update("""
                UPDATE payment SET payment_method = 'KARTA_ONLINE', payment_status = 'OPLACONA', paid_at = NOW()
                WHERE id_order IN (SELECT id_order FROM user_order WHERE id_user = ?)
                """, customerId);
        assertHistoryProtected(6);
    }

    @Test
    void preservesCancelledOrderAndRefundHistory() throws Exception {
        bookAppointment();
        jdbc.update("UPDATE user_order SET order_status = 'ANULOWANE' WHERE id_user = ?", customerId);
        releaseSlots();
        jdbc.update("""
                UPDATE payment SET payment_method = 'KARTA_ONLINE', payment_status = 'ZWROCONA', paid_at = NOW()
                WHERE id_order IN (SELECT id_order FROM user_order WHERE id_user = ?)
                """, customerId);
        jdbc.update("""
                INSERT INTO payment_refund (id_payment, idempotency_key, amount, currency, refund_status, requested_at)
                SELECT p.id_payment, 'user-deletion-refund', p.amount, p.currency, 'SUCCEEDED', NOW()
                FROM payment p JOIN user_order o ON o.id_order = p.id_order WHERE o.id_user = ?
                """, customerId);
        assertThat(bookingState().getFirst()).containsEntry("refund_status", "SUCCEEDED");
        assertHistoryProtected(1);
    }

    @Test
    void accountWithoutOrdersCanBeDeletedAfterExpiredTokenCleanup(
            @Autowired PasswordResetTokenRepository tokens) throws Exception {
        String rawToken = "expired-reset-link";
        User customer = users.findById(customerId).orElseThrow();
        String tokenHash = sha256Hex(rawToken);
        tokens.save(createPasswordResetToken(customer, tokenHash, clock.instant().minusSeconds(1)));
        assertThat(tokens.findByToken(tokenHash).orElseThrow().getExpiryDate()).isBefore(clock.instant());

        mvc.perform(delete("/users/{id}", customerId).with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Nie można usunąć użytkownika z tokenem resetowania hasła"));

        mvc.perform(post("/reset-password").contentType("application/json").content("""
                {"token":"%s","newPassword":"testPassword123","confirmPassword":"testPassword123"}
                """.formatted(rawToken)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Token expired"));
        assertThat(tokens.findByToken(tokenHash)).isEmpty();

        mvc.perform(delete("/users/{id}", customerId).with(admin()))
                .andExpect(status().isNoContent());
        assertThat(customerExists()).isFalse();
    }

    @Test
    void respectsTheResetTokenForeignKeyEvenWithoutOrders() throws Exception {
        jdbc.update("""
                INSERT INTO password_reset_token (id_user, token, expiry_date)
                VALUES (?, REPEAT('b', 64), NOW() + INTERVAL 1 HOUR)
                """, customerId);

        mvc.perform(delete("/users/{id}", customerId).with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Nie można usunąć użytkownika z tokenem resetowania hasła"));

        assertThat(customerExists()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_token WHERE id_user = ?",
                Long.class, customerId)).isOne();
    }

    @Test
    void keepsSelfDeletionForbiddenAndMissingAccountNotFound() throws Exception {
        mvc.perform(delete("/users/{id}", adminId).with(admin())).andExpect(status().isForbidden());
        assertThat(users.existsById(adminId)).isTrue();
        mvc.perform(delete("/users/{id}", Long.MAX_VALUE).with(admin())).andExpect(status().isNotFound());
    }

    @Test
    void deletionWaitsForAnUncommittedBookingAndThenRejectsIt() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<Integer> deletion = transactions.execute(tx -> {
                bookForAdmin(users.findById(customerId).orElseThrow());
                Future<Integer> pending = executor.submit(this::deleteCustomer);
                // Observe the actual waiting statement on a second MySQL connection before committing.
                await().atMost(10, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM information_schema.processlist
                        WHERE id <> CONNECTION_ID() AND LOWER(info) LIKE '%from %user%for update%')
                        """, Boolean.class));
                return pending;
            });

            assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(409);
            assertThat(customerExists()).isTrue();
            assertThat(bookingState()).hasSize(6);
        }
    }

    @Test
    void bookingWithAnAlreadyLoadedCustomerCannotSurviveConcurrentDeletion() {
        try (var executor = Executors.newSingleThreadExecutor()) {
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
                User customer = users.findById(customerId).orElseThrow();
                Future<Integer> deletion = executor.submit(this::deleteCustomer);
                await().atMost(10, TimeUnit.SECONDS).until(deletion::isDone);
                assertThat(deletion.resultNow()).isEqualTo(204);
                bookForAdmin(customer);
            })).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(customerExists()).isFalse();
        for (String table : List.of("user_order", "payment", "appointment_slot")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).as(table).isZero();
        }
    }

    private int deleteCustomer() throws Exception {
        return mvc.perform(delete("/users/{id}", customerId).with(admin())).andReturn().getResponse().getStatus();
    }

    private void bookForAdmin(User customer) {
        var request = new OrderCreationDTO(offerId, LocalDateTime.of(2026, 12, 15, 10, 0), PaymentMethod.GOTOWKA);
        orderCreation.bookForAdmin(request, customer, "admin@test.com", false);
    }

    private void releaseSlots() {
        jdbc.update("DELETE FROM appointment_slot WHERE id_order IN (SELECT id_order FROM user_order WHERE id_user = ?)",
                customerId);
    }

    private void assertHistoryProtected(int expectedRows) throws Exception {
        List<Map<String, Object>> before = bookingState();
        assertThat(before).hasSize(expectedRows);
        assertThat(before.getFirst()).containsEntry("owner_user_id", customerId)
                .containsEntry("request_status", "COMPLETED");

        var result = mvc.perform(delete("/users/{id}", customerId).with(admin()));

        assertAll(
                () -> result.andExpect(status().isConflict())
                        .andExpect(jsonPath("$.status").value("CONFLICT"))
                        .andExpect(jsonPath("$.message").value("Nie można usunąć użytkownika z historią zamówień")),
                () -> assertThat(customerExists()).isTrue(),
                () -> assertThat(bookingState()).isEqualTo(before)
        );
    }

    private void bookAppointment() throws Exception {
        mvc.perform(post("/orders").with(as(customerId, "johndoe@example.com", Role.USER))
                        .header("Idempotency-Key", "user-deletion-booking")
                        .contentType("application/json")
                        .content("""
                                {"idOffer":%d,"visitDate":"2026-12-15T10:00:00","paymentMethod":"GOTOWKA"}
                                """.formatted(offerId)))
                .andExpect(status().isCreated());
    }

    private boolean customerExists() {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM `user` WHERE id_user = ?)", Boolean.class, customerId);
    }

    private List<Map<String, Object>> bookingState() {
        return jdbc.queryForList("""
                SELECT o.id_order, o.order_status, o.visit_date, o.version, p.id_payment, p.payment_status,
                       p.payment_method, p.amount, p.paid_at, s.id_appointment_slot, s.visit_date AS unit_start,
                       r.id_payment_refund, r.refund_status, i.owner_user_id, i.status AS request_status
                FROM user_order o
                JOIN payment p ON p.id_order = o.id_order
                LEFT JOIN appointment_slot s ON s.id_order = o.id_order
                LEFT JOIN payment_refund r ON r.id_payment = p.id_payment
                LEFT JOIN idempotency_request i ON i.payment_id = p.id_payment
                WHERE o.id_user = ? ORDER BY s.visit_date
                """, customerId);
    }

    private RequestPostProcessor admin() {
        return as(adminId, "admin@test.com", Role.ADMIN);
    }

    private RequestPostProcessor as(long id, String email, Role role) {
        var principal = new UserPrincipal(id, email, "", role);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }
}
