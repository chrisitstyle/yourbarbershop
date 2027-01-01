package pl.barbershopproject.barbershop.auth.refresh;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.user.User;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int REFRESH_TOKEN_BYTES = 64;

    private final RefreshTokenRepository refreshTokenRepository;
    private final Clock clock;

    private final RefreshTokenProperties refreshTokenProperties;

    @Transactional
    public String createRefreshToken(User user, HttpServletRequest request) {
        return createRefreshTokenInternal(user, request, clock.instant());
    }

    @Transactional
    public RefreshTokenRotation rotateRefreshToken(String rawRefreshToken, HttpServletRequest request) {
        String oldTokenHash = hashToken(rawRefreshToken);

        RefreshToken oldToken = refreshTokenRepository.findForUpdateByTokenHash(oldTokenHash)
                .orElseThrow(() -> new InvalidRefreshTokenException("Invalid refresh token"));

        Instant now = clock.instant();
        if (oldToken.isRevoked() || oldToken.isExpired(now)) {
            throw new InvalidRefreshTokenException("Refresh token expired or revoked");
        }

        oldToken.setRevokedAt(now);

        String newRawToken = createRefreshTokenInternal(oldToken.getUser(), request, now);
        oldToken.setReplacedByTokenHash(hashToken(newRawToken));

        refreshTokenRepository.save(oldToken);

        // The controller builds the JWT after the rotation transaction closes.
        Hibernate.initialize(oldToken.getUser());
        return new RefreshTokenRotation(oldToken.getUser(), newRawToken);
    }

    @Transactional
    public void revokeRefreshToken(String rawRefreshToken) {
        String tokenHash = hashToken(rawRefreshToken);

        refreshTokenRepository.findForUpdateByTokenHash(tokenHash).ifPresent(token -> {
            if (!token.isRevoked()) {
                token.setRevokedAt(clock.instant());
                refreshTokenRepository.save(token);
            }
        });
    }

    private String createRefreshTokenInternal(User user, HttpServletRequest request, Instant now) {
        String rawToken = generateSecureToken();
        String tokenHash = hashToken(rawToken);

        RefreshToken refreshToken = RefreshToken.builder()
                .tokenHash(tokenHash)
                .user(user)
                .createdAt(now)
                .expiresAt(now.plus(refreshTokenProperties.tokenLifetime()))
                .userAgent(truncateUserAgent(request.getHeader("User-Agent")))
                .ipAddress(resolveClientIp(request))
                .build();

        refreshTokenRepository.save(refreshToken);

        return rawToken;
    }

    private String generateSecureToken() {
        byte[] randomBytes = new byte[REFRESH_TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(randomBytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }

    /** Shortens the header to the column length without splitting a supplementary character. */
    private static @Nullable String truncateUserAgent(@Nullable String userAgent) {
        if (userAgent == null
                || userAgent.codePointCount(0, userAgent.length()) <= RefreshToken.USER_AGENT_MAX_LENGTH) {
            return userAgent;
        }

        return userAgent.substring(0, userAgent.offsetByCodePoints(0, RefreshToken.USER_AGENT_MAX_LENGTH));
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");

        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }

        return request.getRemoteAddr();
    }
}
