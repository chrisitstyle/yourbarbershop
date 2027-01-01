package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.INVALID_JWT;

/** Checks the plain-text response to rejected credentials and the other outcomes of a login request. */
class LoginErrorHttpIntegrationTest extends BaseIntegrationTest {

    private static final String LOGIN_OPERATION = "POST /login";
    private static final String PLAIN_TEXT = "text/plain;charset=UTF-8";
    private static final String REJECTED_CREDENTIALS_MESSAGE = "Nieprawidłowy email lub hasło";
    private static final String VALID_CREDENTIALS = credentials("johndoe@example.com", "test1234");
    private static final String WRONG_PASSWORD = credentials("johndoe@example.com", "incorrect");
    private static final String UNKNOWN_ACCOUNT = credentials("unknown@example.com", "incorrect");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpApiClient client;
    private ErrorResponseContract contract;

    @BeforeEach
    void loadDocument() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** An empty value sends no Accept header. Identical responses do not reveal whether the account exists. */
    @ParameterizedTest(name = "Accept: {0}")
    @ValueSource(strings = {"", "*/*", "application/json", "text/plain", "text/html", "application/xml",
            "application/problem+json"})
    void rejectedCredentialsAreAlwaysPlainText(String accept) throws Exception {
        for (String credentials : new String[]{WRONG_PASSWORD, UNKNOWN_ACCOUNT}) {
            HttpResponse<String> response = contract.assertError(401, LOGIN_OPERATION, "/login", ANONYMOUS, credentials,
                    Map.of(HttpHeaders.ACCEPT, accept));

            assertThat(contentType(response)).isEqualTo(PLAIN_TEXT);
            assertThat(response.body()).isEqualTo(REJECTED_CREDENTIALS_MESSAGE);
            assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).isEmpty();
        }
    }

    @Test
    void validCredentialsReturnTokensAsJson() throws Exception {
        HttpResponse<String> response = client.send("POST", "/login", ANONYMOUS, VALID_CREDENTIALS, Map.of());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(contentType(response)).isEqualTo("application/json");
        assertThat(objectMapper.readTree(response.body()).path("accessToken").asString("")).isNotBlank();
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE))
                .anyMatch(cookie -> cookie.startsWith("refresh_token="));
    }

    @Test
    void invalidBearerTokenIsStillAJsonError() throws Exception {
        HttpResponse<String> response = contract.assertError(401, LOGIN_OPERATION, "/login", INVALID_JWT,
                VALID_CREDENTIALS, Map.of());

        assertThat(contentType(response)).isEqualTo("application/json");
        assertThat(objectMapper.readTree(response.body()).propertyNames())
                .containsExactlyInAnyOrder("timestamp", "status", "error");
    }

    @Test
    void rejectedCredentialsCountTowardsTheRequestLimit() throws Exception {
        Map<String, String> sameAddress = Map.of("X-Forwarded-For", "rejected-login-client");
        for (int attempt = 0; attempt < 5; attempt++) {
            contract.assertError(401, LOGIN_OPERATION, "/login", ANONYMOUS, WRONG_PASSWORD, sameAddress);
        }

        HttpResponse<String> blocked = contract.assertError(429, LOGIN_OPERATION, "/login", ANONYMOUS,
                VALID_CREDENTIALS, sameAddress);

        assertThat(contentType(blocked)).isEqualTo(PLAIN_TEXT);
        assertThat(blocked.headers().firstValueAsLong(HttpHeaders.RETRY_AFTER).orElseThrow()).isBetween(1L, 300L);
        assertThat(client.send("POST", "/login", ANONYMOUS, VALID_CREDENTIALS, Map.of()).statusCode()).isEqualTo(200);
    }

    private static String contentType(HttpResponse<String> response) {
        return response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("");
    }

    private static String credentials(String email, String password) {
        return "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password);
    }
}
