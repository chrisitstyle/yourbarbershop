package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import pl.barbershopproject.barbershop.auth.exception.InvalidCaptchaException;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.createPasswordResetToken;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.sha256Hex;

/**
 * Requires every operation that saves a submitted password to apply the same rules: at least 15 Unicode code points
 * and at most 72 bytes in UTF-8. Every accepted password must allow login and no rejected one may change any data.
 */
@ExtendWith(OutputCaptureExtension.class)
class NewPasswordHttpIntegrationTest extends BaseIntegrationTest {

    private static final String REGISTRATION = "/register";
    private static final String PASSWORD_RESET = "/reset-password";
    private static final String USER_CREATION = "/users";

    private static final String PASSWORD_TOO_LONG = "Hasło nie może przekraczać 72 bajtów w kodowaniu UTF-8";
    private static final String INVALID_NEW_PASSWORD =
            "Hasło musi mieć co najmniej 15 znaków i nie może składać się wyłącznie z białych znaków";
    private static final String VALID_PASSWORD = "Secret password 123";
    private static final String NEW_EMAIL = "new@example.com";
    private static final String EXISTING_EMAIL = "johndoe@example.com";
    private static final String RESET_TOKEN = "reset-token";
    private static final Instant UPCOMING_EXPIRY = Instant.parse("2026-01-16T12:30:00Z");
    private static final Instant ELAPSED_EXPIRY = Instant.parse("2026-01-16T11:59:59Z");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    private final DomainEventRecorder eventRecorder = new DomainEventRecorder();
    private AuditLogAwaiter auditLogAwaiter;
    private HttpApiClient client;
    private ErrorResponseContract contract;

    @BeforeEach
    void setUp() throws Exception {
        applicationContext.addApplicationListener(eventRecorder);
        auditLogAwaiter = new AuditLogAwaiter(jdbc, eventRecorder);
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
    }

    /** Waits for the remaining audit entries, because the next test reuses the same tables and identifiers. */
    @AfterEach
    void tearDown() {
        try {
            auditLogAwaiter.awaitCommittedEntries();
        } finally {
            applicationContext.removeApplicationListener(eventRecorder);
            client.close();
        }
    }

    /** The label replaces the password in the test name. */
    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource
    void acceptedPasswordIsSavedUnchangedAndAllowsLogin(String path, String label, String password,
                                                        CapturedOutput output) throws Exception {
        assertThat(password.codePointCount(0, password.length())).isGreaterThanOrEqualTo(15);
        assertThat(byteCount(password)).isLessThanOrEqualTo(72);
        saveResetToken(UPCOMING_EXPIRY);

        HttpResponse<String> response = submit(path, password);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(path.equals(USER_CREATION) ? 201 : 200);
        String email = path.equals(PASSWORD_RESET) ? EXISTING_EMAIL : NEW_EMAIL;
        String storedHash = passwordHash(email);
        assertThat(passwordEncoder.matches(password, storedHash)).isTrue();
        assertThat(passwordEncoder.matches(password.substring(0, password.length() - 1), storedHash)).isFalse();
        for (String changed : List.of(password.strip(), password.toLowerCase(), password.toUpperCase(),
                Normalizer.normalize(password, Normalizer.Form.NFC),
                Normalizer.normalize(password, Normalizer.Form.NFD))) {
            assertThat(passwordEncoder.matches(changed, storedHash)).isEqualTo(changed.equals(password));
        }
        HttpResponse<String> login = client.send("POST", "/login", ANONYMOUS, objectMapper.writeValueAsString(
                Map.of("email", email, "password", password)), Map.of());
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        assertThat(objectMapper.readTree(login.body()).path("accessToken").asString("")).isNotBlank();
        assertThat(response.body() + login.body() + output.getAll()).doesNotContain(password);
    }

    private static Stream<Arguments> acceptedPasswordIsSavedUnchangedAndAllowsLogin() {
        return forEveryPath(
                new PasswordCase("15 characters, ASCII", "aB".repeat(7) + "c"),
                new PasswordCase("16 characters, ASCII", "aB".repeat(8)),
                new PasswordCase("33 characters, ASCII", "aB".repeat(16) + "c"),
                new PasswordCase("15 characters, Polish letters", "Żą".repeat(7) + "ó"),
                new PasswordCase("15 emoji", "😀".repeat(15)),
                new PasswordCase("18 emoji, 72 bytes", "😀".repeat(18)),
                new PasswordCase("16 code points with combining marks", "e\u0301".repeat(8)),
                new PasswordCase("71 bytes, ASCII", "aB".repeat(35) + "c"),
                new PasswordCase("72 bytes, ASCII", "aB".repeat(36)),
                new PasswordCase("72 bytes, Polish letters", "Żą".repeat(18)),
                new PasswordCase("72 bytes, three-byte characters", "€".repeat(24)),
                new PasswordCase("72 bytes, combining marks", "e\u0301".repeat(24)),
                new PasswordCase("inner spaces", "three  Simple words"),
                new PasswordCase("surrounding spaces", "  Secret pass  "));
    }

    /** An emoji is one code point but two UTF-16 units. A missing password has the same error as an empty one. */
    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource
    void shorterOrBlankPasswordIsRejectedWithoutSideEffects(String path, String label, @Nullable String password,
                                                            CapturedOutput output) throws Exception {
        saveResetToken(UPCOMING_EXPIRY);
        List<Map<String, Object>> initialState = accountState();

        HttpResponse<String> response = submit(path, password);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(contract.differences("POST " + path, response)).isEmpty();
        Map<String, String> expectedErrors = new HashMap<>();
        expectedErrors.put(path.equals(PASSWORD_RESET) ? "newPassword" : "password", INVALID_NEW_PASSWORD);
        if (path.equals(PASSWORD_RESET) && (password == null || password.isBlank())) {
            expectedErrors.put("confirmPassword", "Potwierdzenie hasła nie może być puste");
        }
        assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.valueToTree(expectedErrors));
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(accountState()).isEqualTo(initialState);
        assertThat(eventRecorder.publishedEvents()).isEmpty();
        verifyNoInteractions(captchaService);
        if (password != null && !password.isBlank()) {
            assertThat(response.body() + output.getAll()).doesNotContain(password);
        }
    }

    private static Stream<Arguments> shorterOrBlankPasswordIsRejectedWithoutSideEffects() {
        return forEveryPath(
                new PasswordCase("missing", null),
                new PasswordCase("empty", ""),
                new PasswordCase("14 spaces", " ".repeat(14)),
                new PasswordCase("15 spaces", " ".repeat(15)),
                new PasswordCase("15 mixed whitespace characters", " \t\n\u2003 ".repeat(3)),
                new PasswordCase("14 characters, ASCII", "aB".repeat(7)),
                new PasswordCase("14 characters, Polish letters", "Żą".repeat(7)),
                new PasswordCase("14 emoji, 28 UTF-16 units", "😀".repeat(14)),
                new PasswordCase("14 code points with combining marks", "e\u0301".repeat(7)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource
    void longerPasswordIsRejectedWithoutSideEffects(String path, String label, String password,
                                                    CapturedOutput output) throws Exception {
        assertThat(byteCount(password)).isGreaterThan(72);
        saveResetToken(UPCOMING_EXPIRY);
        List<Map<String, Object>> initialState = accountState();

        HttpResponse<String> response = submit(path, password);

        assertError(PASSWORD_TOO_LONG, response);
        assertThat(contract.differences("POST " + path, response)).isEmpty();
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(accountState()).isEqualTo(initialState);
        assertThat(eventRecorder.publishedEvents()).isEmpty();
        assertThat(output.getAll()).doesNotContain(password);
    }

    private static Stream<Arguments> longerPasswordIsRejectedWithoutSideEffects() {
        return forEveryPath(
                new PasswordCase("73 bytes, ASCII", "a".repeat(73)),
                new PasswordCase("73 bytes, Polish letters", "ą".repeat(36) + "a"),
                new PasswordCase("73 bytes, three-byte characters", "€".repeat(24) + "a"),
                new PasswordCase("73 bytes, emoji", "😀".repeat(18) + "a"),
                new PasswordCase("19 emoji, 76 bytes", "😀".repeat(19)),
                new PasswordCase("73 bytes, combining marks", "e\u0301".repeat(24) + "a"),
                new PasswordCase("73 bytes, trailing space", "a".repeat(72) + " "));
    }

    /** Both passwords have 25 characters. */
    @ParameterizedTest
    @ValueSource(strings = {REGISTRATION, PASSWORD_RESET, USER_CREATION})
    void limitCountsBytesInsteadOfCharacters(String path) throws Exception {
        saveResetToken(UPCOMING_EXPIRY);

        assertError(PASSWORD_TOO_LONG, submit(path, "€".repeat(25)));
        assertThat(submit(path, "a".repeat(25)).statusCode()).isBetween(200, 201);
    }

    /** A short password is rejected before the token is read and a long one rolls back the reset. */
    @Test
    void rejectedPasswordDoesNotConsumeTheResetToken() throws Exception {
        saveResetToken(UPCOMING_EXPIRY);

        assertThat(resetPassword("a".repeat(14), "a".repeat(14)).statusCode()).isEqualTo(400);
        assertError(PASSWORD_TOO_LONG, resetPassword("a".repeat(73), "a".repeat(73)));
        assertThat(resetPassword(VALID_PASSWORD, VALID_PASSWORD).statusCode()).isEqualTo(200);
        assertError("Invalid token", resetPassword("Another password 1", "Another password 1"));

        assertThat(passwordEncoder.matches(VALID_PASSWORD, passwordHash(EXISTING_EMAIL))).isTrue();
    }

    @Test
    void differentPasswordsAreReportedBeforeTheTokenAndTheLimit() throws Exception {
        saveResetToken(UPCOMING_EXPIRY);
        List<Map<String, Object>> initialState = accountState();

        HttpResponse<String> response = resetPassword("a".repeat(73), "b".repeat(73));

        assertError("Hasła nie są takie same.", response);
        assertThat(contract.differences("POST " + PASSWORD_RESET, response)).isEmpty();
        assertThat(accountState()).isEqualTo(initialState);
    }

    @Test
    void invalidResetTokenIsReportedBeforeTheLimit() throws Exception {
        assertError("Invalid token", resetPassword("a".repeat(73), "a".repeat(73)));

        saveResetToken(ELAPSED_EXPIRY);
        assertError("Token expired", resetPassword("a".repeat(73), "a".repeat(73)));
        assertThat(passwordResetTokenRepository.count()).isZero();
    }

    @Test
    void earlierChecksOfNewAccountsTakePrecedenceOverTheLimit() throws Exception {
        String password = "€".repeat(25);

        HttpResponse<String> usedEmail = register(EXISTING_EMAIL, password);
        HttpResponse<String> usedEmailByAdministrator = createUser(EXISTING_EMAIL, password, "USER");
        HttpResponse<String> unknownRole = createUser(NEW_EMAIL, password, "OWNER");
        doThrow(new InvalidCaptchaException("Weryfikacja CAPTCHA nie powiodła się."))
                .when(captchaService).verify(anyString());
        HttpResponse<String> rejectedCaptcha = register(NEW_EMAIL, password);

        assertThat(usedEmail.statusCode()).isEqualTo(422);
        assertThat(usedEmailByAdministrator.statusCode()).isEqualTo(422);
        assertError("Dostępne role: [USER, ADMIN]", unknownRole);
        assertError("Weryfikacja CAPTCHA nie powiodła się.", rejectedCaptcha);
    }

    @Test
    void shortPasswordIsReportedBeforeEveryOtherBusinessRule() throws Exception {
        String password = "a".repeat(14);

        assertInvalidField("password", register(EXISTING_EMAIL, password));
        assertInvalidField("password", createUser(EXISTING_EMAIL, password, "OWNER"));
        assertInvalidField("newPassword", resetPassword(password, VALID_PASSWORD));
        verifyNoInteractions(captchaService);
    }

    private HttpResponse<String> submit(String path, @Nullable String password) throws IOException, InterruptedException {
        return switch (path) {
            case REGISTRATION -> register(NEW_EMAIL, password);
            case PASSWORD_RESET -> resetPassword(password, password);
            case USER_CREATION -> createUser(NEW_EMAIL, password, "USER");
            default -> throw new IllegalArgumentException("Unsupported path: " + path);
        };
    }

    private HttpResponse<String> register(String email, @Nullable String password)
            throws IOException, InterruptedException {
        ObjectNode request = objectMapper.createObjectNode().put("firstname", "Anna").put("lastname", "Nowak")
                .put("email", email).put("password", password).put("captchaToken", "captcha");
        return client.send("POST", REGISTRATION, ANONYMOUS, objectMapper.writeValueAsString(request), Map.of());
    }

    private HttpResponse<String> resetPassword(@Nullable String newPassword, @Nullable String confirmPassword)
            throws IOException, InterruptedException {
        ObjectNode request = objectMapper.createObjectNode().put("token", RESET_TOKEN)
                .put("newPassword", newPassword).put("confirmPassword", confirmPassword);
        return client.send("POST", PASSWORD_RESET, ANONYMOUS, objectMapper.writeValueAsString(request), Map.of());
    }

    private HttpResponse<String> createUser(String email, @Nullable String password, String role)
            throws IOException, InterruptedException {
        ObjectNode request = objectMapper.createObjectNode().put("firstname", "Anna").put("lastname", "Nowak")
                .put("email", email).put("password", password).put("role", role);
        return client.send("POST", USER_CREATION, ADMIN, objectMapper.writeValueAsString(request), Map.of());
    }

    private void saveResetToken(Instant expiry) {
        passwordResetTokenRepository.save(createPasswordResetToken(
                userRepository.findByEmail(EXISTING_EMAIL).orElseThrow(), sha256Hex(RESET_TOKEN), expiry));
    }

    private String passwordHash(String email) {
        return userRepository.findByEmail(email).orElseThrow().getPassword();
    }

    private static int byteCount(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length;
    }

    private static Stream<Arguments> forEveryPath(PasswordCase... passwordCases) {
        return Stream.of(REGISTRATION, PASSWORD_RESET, USER_CREATION).flatMap(path -> Stream.of(passwordCases)
                .map(passwordCase -> Arguments.of(path, passwordCase.label(), passwordCase.password())));
    }

    private void assertInvalidField(String field, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()))
                .isEqualTo(objectMapper.valueToTree(Map.of(field, INVALID_NEW_PASSWORD)));
    }

    private void assertError(String message, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
        assertThat(error.path("message").asString(null)).isEqualTo(message);
        assertThat(error.path("status").asString(null)).isEqualTo("BAD_REQUEST");
    }

    /** Row checksums of every table that a registration, a reset or an account creation changes. */
    private List<Map<String, Object>> accountState() {
        auditLogAwaiter.awaitCommittedEntries();
        return jdbc.queryForList("CHECKSUM TABLE user, password_reset_token, refresh_token, audit_logs");
    }

    /** The label describes the password in the test report. */
    private record PasswordCase(String label, @Nullable String password) {
    }
}
