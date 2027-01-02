package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.event.AbstractAuthenticationEvent;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;

/**
 * Keeps login independent of the rules for new passwords. Accounts created under earlier rules can have passwords of
 * any length, and the response to a rejected password must not reveal which rule it breaks.
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordLoginHttpIntegrationTest extends BaseIntegrationTest {

    private static final String LOGIN_OPERATION = "POST /login";
    private static final String EXISTING_EMAIL = "johndoe@example.com";
    private static final String UNKNOWN_EMAIL = "unknown@example.com";
    private static final String REJECTED_CREDENTIALS_MESSAGE = "Nieprawidłowy email lub hasło";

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
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    private final List<AbstractAuthenticationEvent> authenticationEvents = new CopyOnWriteArrayList<>();
    private final ApplicationListener<AbstractAuthenticationEvent> authenticationListener = authenticationEvents::add;
    private HttpApiClient client;
    private ErrorResponseContract contract;

    @BeforeEach
    void setUp() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        applicationContext.addApplicationListener(authenticationListener);
    }

    @AfterEach
    void tearDown() {
        applicationContext.removeApplicationListener(authenticationListener);
        client.close();
    }

    /** The label replaces the password in the test name. */
    @ParameterizedTest(name = "{0}")
    @MethodSource
    void existingPasswordWithinTheByteLimitStillAllowsLogin(String label, String password, CapturedOutput output)
            throws Exception {
        saveExistingPassword(password);

        HttpResponse<String> response = login(EXISTING_EMAIL, password);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(objectMapper.readTree(response.body()).path("accessToken").asString("")).isNotBlank();
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE))
                .anyMatch(cookie -> cookie.startsWith("refresh_token="));
        assertThat(response.body() + output.getAll()).doesNotContain(password);
    }

    private static Stream<Arguments> existingPasswordWithinTheByteLimitStillAllowsLogin() {
        return Stream.of(
                Arguments.of("6 characters", "qZ7!xW"),
                Arguments.of("7 characters", "qZ7!xWv"),
                Arguments.of("8 characters", "qZ7!xWvK"),
                Arguments.of("14 characters", "qZ7!xWvKqZ7!xW"),
                Arguments.of("33 characters", "qZ7".repeat(11)),
                Arguments.of("72 characters", "qZ7!".repeat(18)),
                Arguments.of("4 emoji", "😀".repeat(4)),
                Arguments.of("18 emoji, 72 bytes", "😀".repeat(18)),
                Arguments.of("surrounding spaces", "  qZ7!xWvK  "));
    }

    /** BCrypt compares only the first 72 bytes, so without the limit the added text would be ignored. */
    @ParameterizedTest(name = "{0}")
    @MethodSource
    void passwordAboveTheByteLimitIsRejectedLikeAWrongOneBeforeAuthentication(String label, String existingPassword,
                                                                              String submittedPassword,
                                                                              CapturedOutput output) throws Exception {
        saveExistingPassword(existingPassword);
        HttpResponse<String> wrongPassword = login(EXISTING_EMAIL, "incorrect");
        assertThat(authenticationEvents).hasSize(1);

        for (String email : List.of(EXISTING_EMAIL, UNKNOWN_EMAIL)) {
            HttpResponse<String> response = login(email, submittedPassword);

            assertSameRejection(wrongPassword, response);
            assertThat(authenticationEvents).hasSize(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token", Long.class)).isZero();
        assertThat(passwordEncoder.matches(existingPassword, existingPasswordHash())).isTrue();
        assertThat(output.getAll()).doesNotContain(submittedPassword);
    }

    private static Stream<Arguments> passwordAboveTheByteLimitIsRejectedLikeAWrongOneBeforeAuthentication() {
        return Stream.of(
                Arguments.of("73 bytes, ASCII", "a".repeat(72), "a".repeat(73)),
                Arguments.of("75 bytes in 27 characters", "€".repeat(24), "€".repeat(24) + "xyz"),
                Arguments.of("19 emoji, 76 bytes", "😀".repeat(18), "😀".repeat(19)),
                Arguments.of("one million characters", "a".repeat(72), "a".repeat(1_000_000)));
    }

    /** Before the limit of new passwords was enforced, BCrypt silently ignored everything after 72 bytes. */
    @Test
    void existingPasswordAboveTheByteLimitNeedsAReset() throws Exception {
        String password = "qZ7!".repeat(20);
        saveExistingPassword(password.substring(0, 72));

        assertSameRejection(login(EXISTING_EMAIL, "incorrect"), login(EXISTING_EMAIL, password));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 14, 33, 72})
    void wrongPasswordOfAnyLengthHasTheSameResponse(int length) throws Exception {
        HttpResponse<String> reference = login(UNKNOWN_EMAIL, "incorrect");

        assertSameRejection(reference, login(EXISTING_EMAIL, "x".repeat(length)));
        assertSameRejection(reference, login(UNKNOWN_EMAIL, "x".repeat(length)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "               "})
    void blankPasswordIsStillAFieldError(String password) throws Exception {
        HttpResponse<String> response = login(EXISTING_EMAIL, password);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()))
                .isEqualTo(objectMapper.valueToTree(Map.of("password", "Hasło jest wymagane")));
        assertThat(contract.differences(LOGIN_OPERATION, response)).isEmpty();
        assertThat(authenticationEvents).isEmpty();
    }

    @Test
    void passwordsAboveTheByteLimitCountTowardsTheRequestLimit() throws Exception {
        Map<String, String> sameAddress = Map.of("X-Forwarded-For", "203.0.113.21");
        String tooLong = credentials(EXISTING_EMAIL, "a".repeat(73));
        for (int attempt = 0; attempt < 5; attempt++) {
            contract.assertError(401, LOGIN_OPERATION, "/login", ANONYMOUS, tooLong, sameAddress);
        }

        contract.assertError(429, LOGIN_OPERATION, "/login", ANONYMOUS, tooLong, sameAddress);
    }

    private void assertSameRejection(HttpResponse<String> reference, HttpResponse<String> response) {
        assertThat(reference.statusCode()).isEqualTo(401);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue("text/plain;charset=UTF-8");
        assertThat(response.body()).isEqualTo(REJECTED_CREDENTIALS_MESSAGE).isEqualTo(reference.body());
        assertThat(response.headers().map().keySet()).isEqualTo(reference.headers().map().keySet());
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(contract.differences(LOGIN_OPERATION, response)).isEmpty();
    }

    private HttpResponse<String> login(String email, String password) throws IOException, InterruptedException {
        return client.send("POST", "/login", ANONYMOUS, credentials(email, password), Map.of());
    }

    private String credentials(String email, String password) {
        return objectMapper.writeValueAsString(Map.of("email", email, "password", password));
    }

    private void saveExistingPassword(String password) {
        jdbc.update("UPDATE user SET password = ? WHERE email = ?", passwordEncoder.encode(password), EXISTING_EMAIL);
    }

    private String existingPasswordHash() {
        return jdbc.queryForObject("SELECT password FROM user WHERE email = ?", String.class, EXISTING_EMAIL);
    }
}
