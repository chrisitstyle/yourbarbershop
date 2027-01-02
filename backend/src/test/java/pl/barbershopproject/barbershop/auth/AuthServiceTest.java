package pl.barbershopproject.barbershop.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import pl.barbershopproject.barbershop.auth.captcha.CaptchaService;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.auth.exception.PasswordMismatchException;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetService;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetToken;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.utils.testentities.AuthTestEntities.createAuthRequest;
import static pl.barbershopproject.barbershop.utils.testentities.AuthTestEntities.createForgotPasswordRequest;
import static pl.barbershopproject.barbershop.utils.testentities.AuthTestEntities.createRegisterRequest;
import static pl.barbershopproject.barbershop.utils.testentities.AuthTestEntities.createResetPasswordRequest;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.createPasswordResetToken;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.sha256Hex;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUser;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUserPrincipal;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.userBuilder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String ACCESS_TOKEN = "access-token";
    private static final String ENCODED_PASSWORD = "encoded-password";
    private static final String ENCODED_NEW_PASSWORD = "encoded-new-password";
    private static final Instant EXPIRED_PASSWORD_RESET_TOKEN_EXPIRY =
            Instant.parse("2020-01-16T12:00:00Z");

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-16T12:00:00Z"), ZoneOffset.UTC);

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Mock
    private CaptchaService captchaService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = authServiceFor(TrustedFrontend.LOCAL);
    }

    private AuthService authServiceFor(TrustedFrontend frontend) {
        return new AuthService(userRepository, passwordEncoder, jwtService, authenticationManager,
                captchaService, eventPublisher, frontend,
                new PasswordResetService(passwordResetTokenRepository, userRepository, passwordEncoder, clock, eventPublisher));
    }

    @Test
    void register_ReturnsAuthResultAndPublishesEvent_WhenEmailIsFree() {
        // given
        RegisterRequest request = createRegisterRequest();

        when(userRepository.findByEmail(request.email()))
                .thenReturn(Optional.empty());

        when(passwordEncoder.encode(request.password()))
                .thenReturn(ENCODED_PASSWORD);

        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User savedUser = invocation.getArgument(0);
            savedUser.setIdUser(1L);
            return savedUser;
        });

        when(jwtService.generateAccessToken(any(UserPrincipal.class)))
                .thenReturn(ACCESS_TOKEN);

        // when
        AuthResult result = authService.register(request);

        // then
        assertEquals(ACCESS_TOKEN, result.accessToken());
        assertNotNull(result.user());
        assertEquals(1L, result.user().getIdUser());
        assertEquals(request.firstname(), result.user().getFirstname());
        assertEquals(request.lastname(), result.user().getLastname());
        assertEquals(request.email(), result.user().getEmail());
        assertEquals(Role.USER, result.user().getRole());

        verify(captchaService).verify(request.captchaToken());
        verify(userRepository).findByEmail(request.email());

        ArgumentCaptor<User> userCaptor =
                ArgumentCaptor.forClass(User.class);

        verify(userRepository).save(userCaptor.capture());

        User savedUser = userCaptor.getValue();

        assertEquals(request.firstname(), savedUser.getFirstname());
        assertEquals(request.lastname(), savedUser.getLastname());
        assertEquals(request.email(), savedUser.getEmail());
        assertEquals(ENCODED_PASSWORD, savedUser.getPassword());
        assertEquals(Role.USER, savedUser.getRole());

        ArgumentCaptor<UserRegisteredEvent> eventCaptor =
                ArgumentCaptor.forClass(UserRegisteredEvent.class);

        verify(eventPublisher).publishEvent(eventCaptor.capture());

        UserRegisteredEvent event = eventCaptor.getValue();

        assertEquals(request.email(), event.email());
        assertEquals(request.firstname(), event.firstname());

        ArgumentCaptor<UserPrincipal> principalCaptor = ArgumentCaptor.forClass(UserPrincipal.class);

        verify(jwtService).generateAccessToken(principalCaptor.capture());

        UserPrincipal principal = principalCaptor.getValue();

        assertEquals(savedUser.getIdUser(), principal.userId());
        assertEquals(savedUser.getEmail(), principal.email());
        assertEquals(savedUser.getPassword(), principal.passwordHash());
        assertEquals(savedUser.getRole(), principal.role());
    }

    @Test
    void register_ThrowsEmailAlreadyExistsException_WhenEmailAlreadyExists() {
        // given
        RegisterRequest request = createRegisterRequest();
        User existingUser = createUser();

        when(userRepository.findByEmail(request.email()))
                .thenReturn(Optional.of(existingUser));

        // when + then
        assertThrows(
                EmailAlreadyExistsException.class,
                () -> authService.register(request)
        );

        verify(captchaService).verify(request.captchaToken());
        verify(userRepository).findByEmail(request.email());

        verify(passwordEncoder, never()).encode(anyString());
        verify(userRepository, never()).save(any(User.class));
        verify(jwtService, never())
                .generateAccessToken(any(UserPrincipal.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void register_ThrowsPasswordTooLongException_WhenPasswordExceedsTheByteLimit() {
        // given
        RegisterRequest request = createRegisterRequest("John", "Doe", "johndoe@example.com", "€".repeat(25),
                "captcha-token");

        // when + then
        assertThrows(PasswordTooLongException.class, () -> authService.register(request));

        verify(captchaService).verify(request.captchaToken());
        verify(userRepository).findByEmail(request.email());
        verifyNoMoreInteractions(userRepository);
        verifyNoInteractions(passwordEncoder, jwtService, eventPublisher);
    }

    @Test
    void authenticate_ThrowsBadCredentialsExceptionBeforeAuthentication_WhenPasswordExceedsTheByteLimit() {
        // given
        AuthRequest request = createAuthRequest("johndoe@example.com", "€".repeat(24) + "a");

        // when + then
        assertThrows(BadCredentialsException.class, () -> authService.authenticate(request));

        verifyNoInteractions(authenticationManager, userRepository, passwordEncoder, jwtService);
    }

    @Test
    void authenticate_ThrowsBadCredentialsException_WhenAccountIsDeletedAfterAuthentication() {
        // given
        AuthRequest request = createAuthRequest();
        UserPrincipal principal = givenAuthenticatedPrincipal();
        when(userRepository.findById(principal.userId())).thenReturn(Optional.empty());

        // when + then
        assertThrows(BadCredentialsException.class, () -> authService.authenticate(request));

        verifyNoInteractions(jwtService);
    }

    /** An outage must not look like rejected credentials. */
    @Test
    void authenticate_PropagatesDatabaseFailure_WhenAccountCannotBeRead() {
        // given
        AuthRequest request = createAuthRequest();
        UserPrincipal principal = givenAuthenticatedPrincipal();
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Database unavailable");
        when(userRepository.findById(principal.userId())).thenThrow(failure);

        // when + then
        assertSame(failure, assertThrows(DataAccessResourceFailureException.class,
                () -> authService.authenticate(request)));

        verifyNoInteractions(jwtService);
    }

    @Test
    void authenticate_ReturnsAuthResult_WhenCredentialsAreValid() {
        // given
        AuthRequest request = createAuthRequest();

        User user = userBuilder()
                .idUser(7L)
                .email(request.email())
                .role(Role.ADMIN)
                .build();

        UserPrincipal principal = createUserPrincipal(user);

        Authentication authentication = mock(Authentication.class);

        when(authentication.getPrincipal())
                .thenReturn(principal);

        when(authenticationManager.authenticate(any()))
                .thenReturn(authentication);

        when(userRepository.findById(principal.userId()))
                .thenReturn(Optional.of(user));

        when(jwtService.generateAccessToken(principal))
                .thenReturn(ACCESS_TOKEN);

        // when
        AuthResult result = authService.authenticate(request);

        // then
        assertEquals(ACCESS_TOKEN, result.accessToken());
        assertEquals(user, result.user());
        assertEquals(7L, result.user().getIdUser());
        assertEquals(Role.ADMIN, result.user().getRole());

        verify(authenticationManager).authenticate(
                argThat(authenticationToken ->
                        request.email().equals(authenticationToken.getPrincipal())
                                && request.password().equals(authenticationToken.getCredentials())
                )
        );

        verify(userRepository).findById(principal.userId());
        verify(jwtService).generateAccessToken(principal);
    }

    @ParameterizedTest
    @CsvSource({"LOCAL, http://localhost:3000", "PRODUCTION, https://yourbarbershop.vercel.app"})
    void forgotPassword_SavesHashedPasswordResetTokenAndPublishesEvent_WhenUserExists(
            TrustedFrontend frontend, String expectedOrigin) {
        // given
        ForgotPasswordRequest request = createForgotPasswordRequest();

        User user = userBuilder()
                .email(request.email())
                .build();

        when(userRepository.findForUpdateByEmail(request.email())).thenReturn(Optional.of(user));

        // when
        authServiceFor(frontend).forgotPassword(request);

        // then
        verify(captchaService).verify(request.captchaToken());
        verify(userRepository).findForUpdateByEmail(request.email());
        verify(passwordResetTokenRepository).deleteByUser(user);

        ArgumentCaptor<PasswordResetToken> tokenCaptor =
                ArgumentCaptor.forClass(PasswordResetToken.class);

        verify(passwordResetTokenRepository).save(tokenCaptor.capture());

        PasswordResetToken savedToken = tokenCaptor.getValue();

        assertEquals(user, savedToken.getUser());
        assertNotNull(savedToken.getToken());
        assertTrue(savedToken.getToken().matches("[0-9a-f]{64}"));

        assertEquals(clock.instant().plusSeconds(30 * 60L), savedToken.getExpiryDate());

        ArgumentCaptor<PasswordResetRequestedEvent> eventCaptor =
                ArgumentCaptor.forClass(PasswordResetRequestedEvent.class);

        verify(eventPublisher).publishEvent(eventCaptor.capture());

        PasswordResetRequestedEvent event = eventCaptor.getValue();

        assertEquals(user.getEmail(), event.email());
        assertEquals(user.getFirstname(), event.firstname());
        assertEquals(30, event.expirationMinutes());
        String prefix = expectedOrigin + "/resetpassword?token=";
        // Keep the entire URL out of failure messages.
        assertTrue(event.resetUrl().startsWith(prefix));
        String rawTokenFromUrl = event.resetUrl().substring(prefix.length());
        assertTrue(rawTokenFromUrl.matches("[A-Za-z0-9_-]{43}"));
        assertFalse(savedToken.getToken().contains(rawTokenFromUrl));
        assertEquals(sha256Hex(rawTokenFromUrl), savedToken.getToken());
        assertFalse(event.toString().contains(rawTokenFromUrl));
        assertFalse(event.toString().contains(user.getEmail()));
    }

    @Test
    void resetUrlEncodesReservedCharactersAsOneQueryValue() {
        String url = authService.buildPasswordResetUrl("a+b/c?d=e&f#% g");

        assertEquals("http://localhost:3000/resetpassword?token=a%2Bb%2Fc%3Fd%3De%26f%23%25%20g", url);
    }

    @Test
    void forgotPassword_DoesNotRevealMissingEmail_WhenUserDoesNotExist() {
        // given
        ForgotPasswordRequest request = createForgotPasswordRequest();

        when(userRepository.findForUpdateByEmail(request.email())).thenReturn(Optional.empty());

        // when
        authService.forgotPassword(request);

        // then
        verify(captchaService).verify(request.captchaToken());
        verify(userRepository).findForUpdateByEmail(request.email());

        verify(passwordResetTokenRepository, never()).deleteByUser(any(User.class));
        verify(passwordResetTokenRepository, never()).save(any(PasswordResetToken.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 60})
    void resetPassword_UpdatesPasswordAndDeletesToken_WhenTokenIsValid(long secondsUntilExpiry) {
        // given
        String rawToken = "valid-reset-token";
        String hashedToken = sha256Hex(rawToken);
        String newPassword = "newPassword123";

        User user = createUser();

        PasswordResetToken passwordResetToken = createPasswordResetToken(
                user,
                hashedToken,
                clock.instant().plusSeconds(secondsUntilExpiry)
        );

        ResetPasswordRequest request = createResetPasswordRequest(
                rawToken,
                newPassword,
                newPassword
        );

        givenLockedToken(passwordResetToken);

        when(passwordEncoder.encode(newPassword)).thenReturn(ENCODED_NEW_PASSWORD);

        // when
        authService.resetPassword(request);

        // then
        assertEquals(ENCODED_NEW_PASSWORD, user.getPassword());

        verify(passwordResetTokenRepository).findForUpdateByTokenAndUser_IdUser(hashedToken, user.getIdUser());
        verify(passwordEncoder).encode(newPassword);
        verify(userRepository).save(user);
        verify(passwordResetTokenRepository).delete(passwordResetToken);
    }

    @Test
    void resetPassword_ThrowsPasswordMismatchException_WhenPasswordsDoNotMatch() {
        // given
        ResetPasswordRequest request = createResetPasswordRequest(
                "raw-reset-token",
                "newPassword123",
                "differentPassword123"
        );

        // when + then
        PasswordMismatchException exception = assertThrows(
                PasswordMismatchException.class,
                () -> authService.resetPassword(request)
        );

        assertEquals("Hasła nie są takie same.", exception.getMessage());

        verifyNoInteractions(passwordResetTokenRepository);
        verify(passwordEncoder, never()).encode(anyString());
        verify(userRepository, never()).save(any(User.class));
        verify(passwordResetTokenRepository, never()).delete(any(PasswordResetToken.class));
    }

    @Test
    void resetPassword_ThrowsInvalidPasswordTokenException_WhenTokenDoesNotExist() {
        // given
        String rawToken = "missing-reset-token";
        String hashedToken = sha256Hex(rawToken);

        ResetPasswordRequest request = createResetPasswordRequest(
                rawToken,
                "newPassword123",
                "newPassword123"
        );

        when(passwordResetTokenRepository.findUserIdByTokenHash(hashedToken))
                .thenReturn(Optional.empty());

        // when + then
        InvalidPasswordTokenException exception = assertThrows(
                InvalidPasswordTokenException.class,
                () -> authService.resetPassword(request)
        );

        assertEquals("Invalid token", exception.getMessage());

        verify(passwordResetTokenRepository).findUserIdByTokenHash(hashedToken);
        verify(passwordEncoder, never()).encode(anyString());
        verify(userRepository, never()).save(any(User.class));
        verify(passwordResetTokenRepository, never()).delete(any(PasswordResetToken.class));
    }

    @Test
    void resetPassword_DeletesTokenAndThrowsInvalidPasswordTokenException_WhenTokenIsExpired() {
        // given
        String rawToken = "expired-reset-token";
        String hashedToken = sha256Hex(rawToken);

        User user = createUser();

        PasswordResetToken expiredToken = createPasswordResetToken(
                user,
                hashedToken,
                EXPIRED_PASSWORD_RESET_TOKEN_EXPIRY
        );

        ResetPasswordRequest request = createResetPasswordRequest(
                rawToken,
                "newPassword123",
                "newPassword123"
        );

        givenLockedToken(expiredToken);

        // when + then
        InvalidPasswordTokenException exception = assertThrows(
                InvalidPasswordTokenException.class,
                () -> authService.resetPassword(request)
        );

        assertEquals("Token expired", exception.getMessage());

        verify(passwordResetTokenRepository).findForUpdateByTokenAndUser_IdUser(hashedToken, user.getIdUser());
        verify(passwordResetTokenRepository).delete(expiredToken);

        verify(passwordEncoder, never()).encode(anyString());
        verify(userRepository, never()).save(any(User.class));
    }

    private UserPrincipal givenAuthenticatedPrincipal() {
        UserPrincipal principal = createUserPrincipal();
        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(principal);
        when(authenticationManager.authenticate(any())).thenReturn(authentication);
        return principal;
    }

    private void givenLockedToken(PasswordResetToken token) {
        User user = token.getUser();
        when(passwordResetTokenRepository.findUserIdByTokenHash(token.getToken()))
                .thenReturn(Optional.of(user.getIdUser()));
        when(userRepository.findForUpdateByIdUser(user.getIdUser())).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findForUpdateByTokenAndUser_IdUser(token.getToken(), user.getIdUser()))
                .thenReturn(Optional.of(token));
    }
}
