package pl.barbershopproject.barbershop.auth.otp;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.auth.AuthResult;
import pl.barbershopproject.barbershop.auth.exception.InvalidEmailLoginCodeException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.valkey.FixedWindowCounter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Issues and verifies single-use email login codes with a cooldown and a fixed attempt window. */
@Service
@RequiredArgsConstructor
public class EmailLoginCodeService {

    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration REQUEST_COOLDOWN = Duration.ofSeconds(60);
    private static final Duration ATTEMPTS_TTL = Duration.ofMinutes(10);

    private static final int MAX_VERIFY_ATTEMPTS = 5;

    private static final String CODE_KEY_PREFIX = "auth:email-login-code:";
    private static final String ATTEMPTS_KEY_PREFIX = "auth:email-login-attempts:";
    private static final String REQUEST_COOLDOWN_KEY_PREFIX = "auth:email-login-request-cooldown:";

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final FixedWindowCounter fixedWindowCounter;
    private final PasswordEncoder passwordEncoder;
    private final EmailSenderService emailSenderService;
    private final JwtService jwtService;

    /**
     * Applies the same cooldown to all addresses and resets attempts when issuing a new code.
     *
     * @param request email address for passwordless login
     */
    public void requestCode(EmailLoginCodeRequest request) {
        String email = normalizeEmail(request.email());

        boolean canSendCode = Boolean.TRUE.equals(
                stringRedisTemplate.opsForValue().setIfAbsent(
                        buildCooldownKey(email),
                        "1",
                        REQUEST_COOLDOWN
                )
        );

        if (!canSendCode) {
            return;
        }

        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);

        if (user == null) {
            return;
        }

        String code = generateCode();
        String codeHash = Objects.requireNonNull(
                passwordEncoder.encode(code),
                "Encoded login code must not be null"
        );

        stringRedisTemplate.opsForValue().set(
                buildCodeKey(email),
                codeHash,
                CODE_TTL
        );

        stringRedisTemplate.delete(buildVerificationAttemptsKey(email));

        int expirationMinutes = (int) CODE_TTL.toMinutes();

        emailSenderService.sendHtmlEmail(
                user.getEmail(),
                LoginCodeEmailTemplate.subject(),
                LoginCodeEmailTemplate.plainText(code, expirationMinutes),
                LoginCodeEmailTemplate.html(code, expirationMinutes)
        );
    }

    /**
     * Consumes a matching code once. An unavailable attempt count is treated as
     * exceeding the limit, while Valkey exceptions propagate without a retry.
     *
     * @param request email address and submitted code
     * @return the authenticated account and its access token
     * @throws InvalidEmailLoginCodeException if verification fails or the attempt limit is exceeded
     */
    public AuthResult verifyCode(EmailLoginCodeVerifyRequest request) {
        String email = normalizeEmail(request.email());

        String codeKey = buildCodeKey(email);
        String verificationAttemptsKey = buildVerificationAttemptsKey(email);

        String storedCodeHash = stringRedisTemplate.opsForValue().get(codeKey);

        if (storedCodeHash == null) {
            throw invalidCodeException();
        }

        Long verificationAttemptCount = fixedWindowCounter.increment(verificationAttemptsKey, ATTEMPTS_TTL);

        if (verificationAttemptCount == null || verificationAttemptCount > MAX_VERIFY_ATTEMPTS) {
            stringRedisTemplate.delete(List.of(codeKey, verificationAttemptsKey));
            throw invalidCodeException();
        }

        if (!passwordEncoder.matches(request.code(), storedCodeHash)) {
            throw invalidCodeException();
        }

        // Only the request that deletes the code may complete login.
        boolean codeConsumed = Boolean.TRUE.equals(stringRedisTemplate.delete(codeKey));

        if (!codeConsumed) {
            throw invalidCodeException();
        }

        stringRedisTemplate.delete(verificationAttemptsKey);

        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(this::invalidCodeException);

        String accessToken = jwtService.generateAccessToken(UserPrincipal.from(user));

        return new AuthResult(accessToken, user);
    }

    private String generateCode() {
        return String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String buildCodeKey(String email) {
        return CODE_KEY_PREFIX + hashEmail(email);
    }

    /** Uses the normalized email hash to keep the address out of the counter key. */
    private String buildVerificationAttemptsKey(String email) {
        return ATTEMPTS_KEY_PREFIX + hashEmail(email);
    }

    private String buildCooldownKey(String email) {
        return REQUEST_COOLDOWN_KEY_PREFIX + hashEmail(email);
    }

    private String hashEmail(String email) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(email.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is not available", ex);
        }
    }

    private InvalidEmailLoginCodeException invalidCodeException() {
        return new InvalidEmailLoginCodeException("Invalid or expired login code");
    }
}
