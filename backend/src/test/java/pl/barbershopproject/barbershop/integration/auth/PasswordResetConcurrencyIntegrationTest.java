package pl.barbershopproject.barbershop.integration.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.auth.AuthService;
import pl.barbershopproject.barbershop.auth.ForgotPasswordRequest;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetResult;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockingDetails;

/** Exercises reset link issuance across independent MySQL transactions. */
class PasswordResetConcurrencyIntegrationTest extends BaseIntegrationTest {

    private static final String EMAIL = "johndoe@example.com";
    private static final String OTHER_EMAIL = "admin@test.com";

    /** Run delivery callbacks inline to observe commit and rollback without timing assumptions. */
    @TestConfiguration
    static class DeliveryTestConfiguration implements AsyncConfigurer {
        @Override
        public Executor getAsyncExecutor() {
            return Runnable::run;
        }
    }

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthService authService;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private TransactionTemplate transactions;

    @MockitoBean
    private EmailSenderService emailSenderService;

    @Test
    void onlyLastIssuerKeepsItsTokenEvenWithAnEarlierReadSnapshot() throws Exception {
        CountDownLatch firstIssued = new CountDownLatch(1);
        CountDownLatch secondRead = new CountDownLatch(1);

        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<String> first = workers.submit(() -> transactions.execute(status -> {
                issue(EMAIL);
                String firstHash = currentHash();
                firstIssued.countDown();
                await(secondRead);
                return firstHash;
            }));

            Future<String> second = workers.submit(() -> transactions.execute(status -> {
                await(firstIssued);
                // Establish a snapshot while the first token is still uncommitted.
                assertEquals(0, passwordResetTokenRepository.count());
                secondRead.countDown();
                issue(EMAIL);
                return currentHash();
            }));

            String firstHash = first.get(15, TimeUnit.SECONDS);
            String secondHash = second.get(15, TimeUnit.SECONDS);

            assertEquals(1, passwordResetTokenRepository.count());
            assertTrue(passwordResetTokenRepository.findByToken(firstHash).isEmpty());
            assertTrue(passwordResetTokenRepository.findByToken(secondHash).isPresent());
        }
    }

    @Test
    void unrelatedAccountCanCommitWhileTheFirstIssuerHoldsItsLocks() throws Exception {
        CountDownLatch firstIssued = new CountDownLatch(1);
        CountDownLatch otherCommitted = new CountDownLatch(1);
        TransactionTemplate issuance = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        issuance.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<?> first = workers.submit(() -> issuance.executeWithoutResult(status -> {
                issue(EMAIL);
                firstIssued.countDown();
                await(otherCommitted);
            }));

            Future<?> other = workers.submit(() -> {
                await(firstIssued);
                issue(OTHER_EMAIL);
                otherCommitted.countDown();
            });

            other.get(15, TimeUnit.SECONDS);
            first.get(15, TimeUnit.SECONDS);
        }

        assertEquals(2, passwordResetTokenRepository.count());
        for (String email : new String[]{EMAIL, OTHER_EMAIL}) {
            User account = userRepository.findByEmail(email).orElseThrow();
            assertTrue(passwordResetTokenRepository.existsByUser_IdUser(account.getIdUser()));
        }
    }

    @Test
    void resetRechecksTheTokenAfterConcurrentReplacement() throws Exception {
        issue(EMAIL);
        String oldHash = currentHash();
        String originalPassword = userRepository.findByEmail(EMAIL).orElseThrow().getPassword();
        CountDownLatch replaced = new CountDownLatch(1);
        CountDownLatch oldTokenVisible = new CountDownLatch(1);

        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<String> replacement = workers.submit(() -> transactions.execute(status -> {
                issue(EMAIL);
                replaced.countDown();
                await(oldTokenVisible);
                return currentHash();
            }));

            Future<PasswordResetResult> reset = workers.submit(() -> transactions.execute(status -> {
                await(replaced);
                assertTrue(passwordResetTokenRepository.findUserIdByTokenHash(oldHash).isPresent());
                oldTokenVisible.countDown();
                return passwordResetService.resetPassword(oldHash, "unused-test-password");
            }));

            String newHash = replacement.get(15, TimeUnit.SECONDS);
            assertEquals(PasswordResetResult.INVALID, reset.get(15, TimeUnit.SECONDS));
            assertTrue(passwordResetTokenRepository.findByToken(newHash).isPresent());
        }

        assertEquals(1, passwordResetTokenRepository.count());
        assertTrue(passwordResetTokenRepository.findByToken(oldHash).isEmpty());
        assertTrue(originalPassword.equals(userRepository.findByEmail(EMAIL).orElseThrow().getPassword()));
    }

    @Test
    void deliveryRequiresCommitAndRollbackRestoresThePreviousToken() {
        transactions.executeWithoutResult(status -> {
            issue(EMAIL);
            assertEquals(0, deliveryCount());
        });

        assertEquals(1, deliveryCount());
        String originalHash = currentHash();

        transactions.executeWithoutResult(status -> {
            issue(EMAIL);
            assertFalse(originalHash.equals(currentHash()));
            assertEquals(1, deliveryCount());
            status.setRollbackOnly();
        });

        assertEquals(1, deliveryCount());
        assertEquals(1, passwordResetTokenRepository.count());
        assertTrue(passwordResetTokenRepository.findByToken(originalHash).isPresent());
    }

    private int deliveryCount() {
        return mockingDetails(emailSenderService).getInvocations().size();
    }

    private void issue(String email) {
        authService.forgotPassword(new ForgotPasswordRequest(email, "test-captcha"));
    }

    private String currentHash() {
        return passwordResetTokenRepository.findAll().getFirst().getToken();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "Concurrent transaction did not reach the checkpoint");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
