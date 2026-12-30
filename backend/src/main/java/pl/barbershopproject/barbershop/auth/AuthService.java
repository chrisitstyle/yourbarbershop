package pl.barbershopproject.barbershop.auth;


import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;
import pl.barbershopproject.barbershop.auth.captcha.CaptchaService;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService.PasswordResetResult;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetToken;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int PASSWORD_RESET_EXPIRATION_MINUTES = 30;
    private static final int PASSWORD_RESET_TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final CaptchaService captchaService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final TrustedFrontend trustedFrontend;
    private final PasswordResetService passwordResetService;

    public AuthResult register(RegisterRequest request) {
        captchaService.verify(request.captchaToken());

        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new EmailAlreadyExistsException("Użytkownik o podanym adresie e-mail już istnieje");
        }

        var user = User.builder()
                .firstname(request.firstname())
                .lastname(request.lastname())
                .email(request.email())
                .password(passwordEncoder.encode(request.password()))
                .role(Role.USER)
                .build();

        userRepository.save(user);

        eventPublisher.publishEvent(
                new UserRegisteredEvent(user.getEmail(), user.getFirstname())
        );

        var accessToken = jwtService.generateAccessToken(
                UserPrincipal.from(user));

        return new AuthResult(accessToken, user);
    }

    public AuthResult authenticate(AuthRequest request) {
        return authenticate(request.email(), request.password());
    }

    public AuthResult authenticate(@NotNull String email, @NotNull String password) {
        var authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(email, password)
        );

        if (!(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new IllegalStateException("Unexpected authentication principal");
        }

        var user = userRepository.findById(principal.userId())
                .orElseThrow();

        var accessToken = jwtService.generateAccessToken(principal);

        return new AuthResult(accessToken, user);
    }

    /**
     * Replaces the user's reset token and publishes the email request in the same transaction.
     * Only the hash is persisted. An unknown email address produces no event or account-specific response.
     */
    @Transactional
    public void forgotPassword(ForgotPasswordRequest request) {
        captchaService.verify(request.captchaToken());

        userRepository.findByEmail(request.email()).ifPresent(user -> {
            String rawToken = generateSecureToken();
            String hashedToken = hashToken(rawToken);

            // only the newest reset link should stay valid
            passwordResetTokenRepository.deleteByUser(user);

            PasswordResetToken passwordResetToken = new PasswordResetToken();

            passwordResetToken.setToken(hashedToken);
            passwordResetToken.setUser(user);
            passwordResetToken.setExpiryDate(
                    clock.instant().plusSeconds(PASSWORD_RESET_EXPIRATION_MINUTES * 60L)
            );

            passwordResetTokenRepository.save(passwordResetToken);

            eventPublisher.publishEvent(
                    new PasswordResetRequestedEvent(
                            user.getEmail(),
                            user.getFirstname(),
                            buildPasswordResetUrl(rawToken),
                            PASSWORD_RESET_EXPIRATION_MINUTES
                    )
            );
        });
    }

    /**
     * Reports token failures only after the reset transaction has committed.
     * An enclosing transaction would allow the rejection to roll back expired-token cleanup.
     *
     * @param request submitted token and password confirmation
     * @throws IllegalArgumentException if the passwords differ
     * @throws InvalidPasswordTokenException if the token is missing, consumed or expired
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    @Transactional(propagation = Propagation.NEVER)
    public void resetPassword(ResetPasswordRequest request) {
        if (!Objects.equals(request.getNewPassword(), request.getConfirmPassword())) {
            throw new IllegalArgumentException("Hasła nie są takie same.");
        }

        PasswordResetResult result = passwordResetService.resetPassword(
                hashToken(request.getToken()), request.getNewPassword());

        switch (result) {
            case SUCCESS -> {
                return;
            }
            case EXPIRED -> throw new InvalidPasswordTokenException("Token expired");
            case INVALID -> throw new InvalidPasswordTokenException("Invalid token");
        }
    }

    /**
     * Uses the profile's trusted origin so request headers and payment settings cannot redirect
     * the reset token. Expanding after encoding treats the token as a single query value.
     *
     * @param rawToken unencoded, single-use token whose hash is stored for verification
     * @return the sensitive URL for the reset email, which must never be logged
     */
    String buildPasswordResetUrl(String rawToken) {
        return UriComponentsBuilder.fromUriString(trustedFrontend.origin())
                .pathSegment("resetpassword")
                .queryParam("token", "{token}")
                .encode()
                .buildAndExpand(rawToken)
                .toUriString();
    }

    private String generateSecureToken() {
        byte[] randomBytes = new byte[PASSWORD_RESET_TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(randomBytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);
    }

    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashedBytes = digest.digest(token.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hashedBytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }
}
