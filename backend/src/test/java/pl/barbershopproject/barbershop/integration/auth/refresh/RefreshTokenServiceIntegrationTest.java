package pl.barbershopproject.barbershop.integration.auth.refresh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.auth.refresh.RefreshToken;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenRepository;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenRotation;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.*;
import java.util.stream.Stream;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

class RefreshTokenServiceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** The controller builds the JWT principal after the rotation transaction has committed. */
    @Test
    void rotateRefreshToken_RevokesOldTokenAndPersistsReplacement() {
        String originalToken = createToken();

        RefreshTokenRotation rotation = refreshTokenService
                .rotateRefreshToken(originalToken, request());

        UserPrincipal principal = UserPrincipal.from(rotation.user());
        assertEquals("johndoe@example.com", principal.email());
        assertEquals(Role.USER, principal.role());

        RefreshToken oldToken = refreshTokenRepository
                .findByTokenHash(sha256(originalToken))
                .orElseThrow();

        RefreshToken newToken = refreshTokenRepository
                .findByTokenHash(sha256(rotation.newRefreshToken()))
                .orElseThrow();

        assertTrue(oldToken.isRevoked());
        assertEquals(clock.instant(), oldToken.getRevokedAt());
        assertEquals(oldToken.getRevokedAt(), newToken.getCreatedAt());

        assertEquals(newToken.getTokenHash(),
                oldToken.getReplacedByTokenHash());

        assertFalse(newToken.isRevoked());
        assertEquals(
                oldToken.getUser().getIdUser(),
                rotation.user().getIdUser());

        MockHttpServletRequest httpRequest = request();

        InvalidRefreshTokenException exception = assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(
                        originalToken,
                        httpRequest));

        assertEquals("Refresh token expired or revoked", exception.getMessage());
    }

    @Test
    void shouldRejectUnknownRefreshToken() {
        MockHttpServletRequest request = request();
        InvalidRefreshTokenException exception = assertThrows(InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken("unknown-token", request));

        assertEquals("Invalid refresh token", exception.getMessage());
    }

    @Test
    void rotationAcceptsTokenAtExpiryAndRejectsItAfterwards() {
        String originalToken = createToken();
        RefreshToken token = refreshTokenRepository.findByTokenHash(sha256(originalToken)).orElseThrow();
        token.setExpiresAt(clock.instant().minusSeconds(1));
        refreshTokenRepository.saveAndFlush(token);

        MockHttpServletRequest request = request();
        InvalidRefreshTokenException expired = assertThrows(InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(originalToken, request));
        assertEquals("Refresh token expired or revoked", expired.getMessage());

        token.setExpiresAt(clock.instant());
        refreshTokenRepository.saveAndFlush(token);
        RefreshTokenRotation rotation = refreshTokenService.rotateRefreshToken(originalToken, request);
        assertNotEquals(originalToken, rotation.newRefreshToken());
    }

    @Test
    void revokeRefreshToken_RejectsSubsequentRotation() {
        String originalToken = createToken();

        refreshTokenService.revokeRefreshToken(originalToken);

        RefreshToken token = refreshTokenRepository
                .findByTokenHash(sha256(originalToken))
                .orElseThrow();

        assertTrue(token.isRevoked());
        assertNotNull(token.getRevokedAt());
        assertNull(token.getReplacedByTokenHash());

        MockHttpServletRequest httpRequest = request();

        InvalidRefreshTokenException exception = assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(
                        originalToken,
                        httpRequest));

        assertEquals("Refresh token expired or revoked", exception.getMessage());
    }

    @Test
    @Timeout(45)
    void rotateRefreshToken_WhenTwoRequestsRace_OnlyOneSucceeds() throws Exception {

        String originalToken = createToken();
        long tokenCountBefore = refreshTokenRepository.count();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Object> rotationTask = () -> {
            ready.countDown();

            if (!start.await(10, SECONDS)) {
                throw new IllegalStateException("Timed out waiting for start signal");
            }

            try {
                return refreshTokenService.rotateRefreshToken(
                        originalToken,
                        request());
            } catch (InvalidRefreshTokenException exception) {
                return exception;
            }
        };

        try {
            Future<Object> first = executor.submit(rotationTask);
            Future<Object> second = executor.submit(rotationTask);

            assertTrue(ready.await(10, SECONDS),
                    "Both requests should be ready");

            start.countDown();

            Object firstResult = first.get(20, SECONDS);
            Object secondResult = second.get(20, SECONDS);

            long successfulRotations = Stream.of(firstResult, secondResult)
                    .filter(RefreshTokenRotation.class::isInstance)
                    .count();

            long rejectedRotations = Stream.of(firstResult, secondResult)
                    .filter(InvalidRefreshTokenException.class::isInstance)
                    .count();

            assertEquals(1L, successfulRotations);
            assertEquals(1L, rejectedRotations);

            InvalidRefreshTokenException rejected =
                    (InvalidRefreshTokenException) Stream.of(firstResult, secondResult)
                            .filter(InvalidRefreshTokenException.class::isInstance)
                            .findFirst()
                            .orElseThrow();

            assertEquals("Refresh token expired or revoked", rejected.getMessage());

            RefreshTokenRotation successful =
                    (RefreshTokenRotation) Stream.of(firstResult, secondResult)
                            .filter(RefreshTokenRotation.class::isInstance)
                            .findFirst()
                            .orElseThrow();

            RefreshToken oldToken = refreshTokenRepository
                    .findByTokenHash(sha256(originalToken))
                    .orElseThrow();

            String replacementHash = sha256(successful.newRefreshToken());

            RefreshToken newToken = refreshTokenRepository
                    .findByTokenHash(replacementHash)
                    .orElseThrow();

            assertTrue(oldToken.isRevoked());
            assertFalse(newToken.isRevoked());

            assertEquals(replacementHash, oldToken.getReplacedByTokenHash());

            assertEquals(tokenCountBefore + 1,
                    refreshTokenRepository.count(),
                    "Only one replacement token should be created");

        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, SECONDS);
        }
    }

    @Test
    @Timeout(45)
    void findForUpdateByTokenHash_BlocksConcurrentTransaction() throws Exception {

        String originalToken = createToken();
        String tokenHash = sha256(originalToken);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        try {
            Future<?> firstTransaction = executor.submit(() ->
                    transactionTemplate.executeWithoutResult(status -> {
                        refreshTokenRepository
                                .findForUpdateByTokenHash(tokenHash)
                                .orElseThrow();

                        lockAcquired.countDown();

                        try {
                            if (!releaseLock.await(15, SECONDS)) {
                                throw new IllegalStateException(
                                        "Timed out waiting to release lock"
                                );
                            }
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }));

            assertTrue(lockAcquired.await(10, SECONDS),
                    "First transaction should acquire the lock");

            Future<?> secondTransaction = executor.submit(() ->
                    transactionTemplate.executeWithoutResult(status -> {
                        secondStarted.countDown();

                        refreshTokenRepository
                                .findForUpdateByTokenHash(tokenHash)
                                .orElseThrow();
                    })
            );

            assertTrue(
                    secondStarted.await(10, SECONDS),
                    "Second transaction should start"
            );
            assertThrows(
                    TimeoutException.class,
                    () -> secondTransaction.get(500, MILLISECONDS),
                    "Second transaction should wait for the lock");

            releaseLock.countDown();

            assertDoesNotThrow(() -> firstTransaction.get(10, SECONDS));
            assertDoesNotThrow(() -> secondTransaction.get(10, SECONDS));

        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, SECONDS);
        }
    }

    private String createToken() {
        User user = userRepository
                .findByEmail("johndoe@example.com")
                .orElseThrow();

        return refreshTokenService.createRefreshToken(user, request());
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "IntegrationTest");
        return request;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
