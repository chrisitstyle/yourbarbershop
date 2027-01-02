package pl.barbershopproject.barbershop.integration.resetpassword;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.auth.AuthService;
import pl.barbershopproject.barbershop.auth.ResetPasswordRequest;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetResult;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetToken;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.createPasswordResetToken;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.sha256Hex;

/** Runs without a test transaction so reads after a reset observe committed MySQL state. */
@AutoConfigureMockMvc
class ResetPasswordControllerIntegrationTest extends BaseIntegrationTest {

    private static final String EXISTING_EMAIL = "johndoe@example.com";
    private static final String SUCCESS_MESSAGE = "Hasło zostało pomyślnie zresetowane.";

    private static final Instant VALID_TOKEN_EXPIRY_DATE =
            Instant.parse("2030-01-01T10:00:00Z");

    private static final Instant EXPIRED_TOKEN_EXPIRY_DATE =
            Instant.parse("2000-01-01T10:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired private AuthService authService;
    @Autowired private PasswordResetService passwordResetService;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @DisplayName("Should reset password and delete token when reset token is valid")
    @Test
    void shouldResetPasswordAndDeleteToken_WhenTokenIsValid() throws Exception {
        // given
        String rawToken = "valid-reset-token";
        String hashedToken = sha256Hex(rawToken);
        String newPassword = "Secret password 123";

        User user = userRepository.findByEmail(EXISTING_EMAIL)
                .orElseThrow();

        PasswordResetToken passwordResetToken = new PasswordResetToken();
        passwordResetToken.setToken(hashedToken);
        passwordResetToken.setUser(user);
        passwordResetToken.setExpiryDate(VALID_TOKEN_EXPIRY_DATE);

        passwordResetTokenRepository.save(passwordResetToken);

        ObjectNode resetPasswordData = createResetPasswordRequest(
                rawToken,
                newPassword,
                newPassword
        );

        // when + then
        mockMvc.perform(post("/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetPasswordData)))
                .andExpect(status().isOk())
                .andExpect(content().string(SUCCESS_MESSAGE));

        User updatedUser = userRepository.findByEmail(EXISTING_EMAIL)
                .orElseThrow();

        assertTrue(passwordEncoder.matches(newPassword, updatedUser.getPassword()));
        assertTrue(passwordResetTokenRepository.findByToken(hashedToken).isEmpty());
    }

    @DisplayName("Should return bad request when reset token does not exist")
    @Test
    void shouldReturnBadRequest_WhenTokenDoesNotExist() throws Exception {
        // given
        User original = customer();
        ObjectNode resetPasswordData = createResetPasswordRequest(
                "missing-reset-token",
                "Secret password 123",
                "Secret password 123"
        );

        // when + then
        mockMvc.perform(post("/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetPasswordData)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid token"))
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"));

        assertTrue(original.getPassword().equals(customer().getPassword()));
    }

    @DisplayName("Should return bad request when reset token is expired")
    @Test
    void shouldReturnBadRequest_WhenTokenIsExpired() throws Exception {
        // given
        String rawToken = "expired-reset-token";
        String hashedToken = sha256Hex(rawToken);

        User user = userRepository.findByEmail(EXISTING_EMAIL)
                .orElseThrow();

        PasswordResetToken expiredToken = new PasswordResetToken();
        expiredToken.setToken(hashedToken);
        expiredToken.setUser(user);
        expiredToken.setExpiryDate(EXPIRED_TOKEN_EXPIRY_DATE);

        passwordResetTokenRepository.save(expiredToken);

        ObjectNode resetPasswordData = createResetPasswordRequest(
                rawToken,
                "Secret password 123",
                "Secret password 123"
        );

        // when + then
        mockMvc.perform(post("/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetPasswordData)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Token expired"))
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"));

        assertTrue(passwordResetTokenRepository.findByToken(hashedToken).isEmpty(),
                "The expired token must be absent after the request transaction completes");
        assertTrue(user.getPassword().equals(customer().getPassword()));
    }

    @DisplayName("Should return bad request when passwords do not match")
    @Test
    void shouldReturnBadRequest_WhenPasswordsDoNotMatch() throws Exception {
        // given
        ObjectNode resetPasswordData = createResetPasswordRequest(
                "any-reset-token",
                "Secret password 123",
                "differentPassword123"
        );

        // when + then
        mockMvc.perform(post("/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetPasswordData)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Hasła nie są takie same."))
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"));
    }

    private ObjectNode createResetPasswordRequest(
            String token,
            String newPassword,
            String confirmPassword
    ) {
        return objectMapper.createObjectNode()
                .put("token", token)
                .put("newPassword", newPassword)
                .put("confirmPassword", confirmPassword);
    }

    @Test
    void expiryInstantIsInclusiveAndTheTokenWorksOnlyOnce() {
        User user = customer();
        ResetPasswordRequest request = issueToken(user, clock.instant());
        jdbc.update("""
                INSERT INTO refresh_token (token_hash, id_user, expires_at)
                VALUES (REPEAT('a', 64), ?, NOW() + INTERVAL 1 DAY)
                """, user.getIdUser());

        authService.resetPassword(request);
        assertTrue(passwordEncoder.matches(request.getNewPassword(), customer().getPassword()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE id_user = ?",
                Integer.class, user.getIdUser()));

        String updatedHash = customer().getPassword();
        InvalidPasswordTokenException failure = assertThrows(InvalidPasswordTokenException.class,
                () -> authService.resetPassword(request));
        assertEquals("Invalid token", failure.getMessage());
        assertTrue(updatedHash.equals(customer().getPassword()));
    }

    @Test
    void expiredTokenCleanupIsCommittedWhenTheCallerReceivesTheException() {
        User user = customer();
        ResetPasswordRequest request = issueToken(user, clock.instant().minusSeconds(1));

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        InvalidPasswordTokenException failure = assertThrows(InvalidPasswordTokenException.class,
                () -> authService.resetPassword(request));

        assertEquals("Token expired", failure.getMessage());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(0, tokenCount(user));
        assertTrue(user.getPassword().equals(customer().getPassword()));
    }

    @Test
    void rejectsAnEnclosingTransactionBeforeConsumingTheToken() {
        User user = customer();
        ResetPasswordRequest request = issueToken(user, clock.instant().minusSeconds(1));

        assertThrows(IllegalTransactionStateException.class, () ->
                transactions.executeWithoutResult(status -> authService.resetPassword(request)));
        assertEquals(1, tokenCount(user));
    }

    @Test
    void passwordWriteFailureRollsBackBothFlushedChanges() {
        User user = customer();
        ResetPasswordRequest request = issueToken(user, clock.instant().plusSeconds(60));

        assertThrows(DataIntegrityViolationException.class, () -> transactions.executeWithoutResult(status -> {
            assertEquals(PasswordResetResult.SUCCESS, passwordResetService.resetPassword(
                    sha256Hex(request.getToken()), request.getNewPassword()));
            entityManager.flush();
            assertEquals(0, tokenCount(user));
            assertTrue(passwordEncoder.matches(request.getNewPassword(), jdbc.queryForObject(
                    "SELECT password FROM `user` WHERE id_user = ?", String.class, user.getIdUser())));

            // Force a real NOT NULL violation after both SQL statements have reached MySQL.
            jdbc.update("UPDATE `user` SET password = NULL WHERE id_user = ?", user.getIdUser());
        }));

        assertTrue(user.getPassword().equals(customer().getPassword()));
        assertTrue(passwordResetTokenRepository.findByToken(sha256Hex(request.getToken())).isPresent());
    }

    @Test
    void onlyOneConcurrentResetCommitsForTheSameToken() throws Exception {
        User user = customer();
        ResetPasswordRequest request = issueToken(user, clock.instant().plusSeconds(60));
        String tokenHash = sha256Hex(request.getToken());
        CountDownLatch readers = new CountDownLatch(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResetAttemptResult> first = executor.submit(() -> tryReset(tokenHash, "firstPassword123", readers));
            Future<ResetAttemptResult> second = executor.submit(() -> tryReset(tokenHash, "secondPassword123", readers));
            ResetAttemptResult left = first.get(20, TimeUnit.SECONDS);
            ResetAttemptResult right = second.get(20, TimeUnit.SECONDS);

            assertNotEquals(left.connectionId(), right.connectionId());
            boolean firstWon = left.result() == PasswordResetResult.SUCCESS;
            assertEquals(PasswordResetResult.SUCCESS, firstWon ? left.result() : right.result());
            assertEquals(PasswordResetResult.INVALID, firstWon ? right.result() : left.result());
            assertTrue(passwordEncoder.matches(firstWon ? "firstPassword123" : "secondPassword123",
                    customer().getPassword()));
            assertEquals(0, tokenCount(user));
        }
    }

    /** Identifies the physical MySQL connection and the outcome of one reset. */
    private record ResetAttemptResult(long connectionId, PasswordResetResult result) {
    }

    /** Both transactions must see the token before either can start consuming it. */
    private ResetAttemptResult tryReset(String tokenHash, String password, CountDownLatch readers) {
        return transactions.execute(status -> {
            long connectionId = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
            assertTrue(passwordResetTokenRepository.findUserIdByTokenHash(tokenHash).isPresent());
            readers.countDown();
            try {
                assertTrue(readers.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
            return new ResetAttemptResult(connectionId, passwordResetService.resetPassword(tokenHash, password));
        });
    }

    private User customer() {
        return userRepository.findByEmail(EXISTING_EMAIL).orElseThrow();
    }

    private int tokenCount(User user) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_token WHERE id_user = ?",
                Integer.class, user.getIdUser());
    }

    private ResetPasswordRequest issueToken(User user, Instant expiry) {
        ResetPasswordRequest request = new ResetPasswordRequest();
        request.setToken("reset-test-token");
        request.setNewPassword("newPassword123");
        request.setConfirmPassword(request.getNewPassword());
        passwordResetTokenRepository.save(createPasswordResetToken(user, sha256Hex(request.getToken()), expiry));
        return request;
    }
}
