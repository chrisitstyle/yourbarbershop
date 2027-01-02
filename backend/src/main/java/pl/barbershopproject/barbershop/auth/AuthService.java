package pl.barbershopproject.barbershop.auth;


import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;
import pl.barbershopproject.barbershop.auth.captcha.CaptchaService;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.auth.exception.PasswordMismatchException;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetResult;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserEmailConflictTranslator;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;
import pl.barbershopproject.barbershop.validation.PasswordConstraints;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final String EMAIL_ALREADY_EXISTS = "Użytkownik o podanym adresie e-mail już istnieje";

    private static final int PASSWORD_RESET_TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final CaptchaService captchaService;
    private final ApplicationEventPublisher eventPublisher;
    private final TrustedFrontend trustedFrontend;
    private final PasswordResetService passwordResetService;

    /**
     * Registers an account and publishes the welcome event only after a successful insert.
     *
     * @param request validated registration details
     * @return the new account and its access token
     * @throws EmailAlreadyExistsException if the email is taken, including a concurrent registration
     * @throws PasswordTooLongException if the password exceeds the byte limit
     */
    public AuthResult register(RegisterRequest request) {
        captchaService.verify(request.captchaToken());

        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new EmailAlreadyExistsException(EMAIL_ALREADY_EXISTS);
        }

        PasswordConstraints.validateNewPasswordByteLength(request.password());
        User user = User.builder()
                .firstname(request.firstname())
                .lastname(request.lastname())
                .email(request.email())
                .password(passwordEncoder.encode(request.password()))
                .role(Role.USER)
                .build();

        UserEmailConflictTranslator.executeWithEmailConflictTranslation(() -> userRepository.save(user), EMAIL_ALREADY_EXISTS);

        eventPublisher.publishEvent(
                new UserRegisteredEvent(user.getEmail(), user.getFirstname())
        );

        String accessToken = jwtService.generateAccessToken(
                UserPrincipal.from(user));

        return new AuthResult(accessToken, user);
    }

    public AuthResult authenticate(AuthRequest request) {
        return authenticate(request.email(), request.password());
    }

    /**
     * Issues an access token after checking the password and reading the account again. The rules for new passwords
     * do not apply, because existing accounts can have shorter passwords. BCrypt ignores everything after the byte
     * limit, so a longer password is rejected before authentication, whether or not the account exists.
     *
     * @param email submitted email address
     * @param password submitted password
     * @return the account and its access token
     * @throws BadCredentialsException if the credentials are wrong, the password exceeds the byte limit or the account
     *                                 was deleted after checking the credentials
     */
    public AuthResult authenticate(@NotNull String email, @NotNull String password) {
        if (PasswordConstraints.exceedsByteLimit(password)) {
            throw new BadCredentialsException("Password exceeds the byte limit");
        }

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(email, password)
        );

        if (!(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new IllegalStateException("Unexpected authentication principal");
        }

        User user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new BadCredentialsException("Account no longer exists"));

        String accessToken = jwtService.generateAccessToken(principal);

        return new AuthResult(accessToken, user);
    }

    /**
     * Verifies CAPTCHA and prepares the same credentials for every submitted address.
     * Only the hash is stored. The response never indicates whether an account exists.
     *
     * @param request validated email address and CAPTCHA response
     */
    public void forgotPassword(ForgotPasswordRequest request) {
        captchaService.verify(request.captchaToken());

        String rawToken = generateSecureToken();
        passwordResetService.requestPasswordReset(request.email(), hashToken(rawToken), buildPasswordResetUrl(rawToken));
    }

    /**
     * Reports token failures only after the reset transaction has committed.
     * An enclosing transaction would allow the rejection to roll back expired-token cleanup.
     *
     * @param request submitted token and password confirmation
     * @throws PasswordMismatchException if the passwords differ
     * @throws InvalidPasswordTokenException if the token is missing, consumed or expired
     * @throws PasswordTooLongException if the password exceeds the byte limit, which leaves a valid token unused
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    @Transactional(propagation = Propagation.NEVER)
    public void resetPassword(ResetPasswordRequest request) {
        if (!Objects.equals(request.getNewPassword(), request.getConfirmPassword())) {
            throw new PasswordMismatchException();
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
