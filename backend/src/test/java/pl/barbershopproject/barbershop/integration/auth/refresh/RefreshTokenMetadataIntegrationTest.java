package pl.barbershopproject.barbershop.integration.auth.refresh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the client metadata stored in MySQL with each refresh token. */
class RefreshTokenMetadataIntegrationTest extends BaseIntegrationTest {

    private static final int COLUMN_LENGTH = 512;
    private static final String SUPPLEMENTARY_CHARACTER = "\uD83D\uDC88";
    private static final String CREDENTIALS = """
            {"email":"johndoe@example.com","password":"test1234"}
            """;

    @LocalServerPort
    private int port;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** A supplementary character takes two Java chars, but one character of the MySQL column. */
    static Stream<Arguments> userAgents() {
        String longestAscii = "a".repeat(COLUMN_LENGTH);
        String longestSupplementary = SUPPLEMENTARY_CHARACTER.repeat(COLUMN_LENGTH);
        String almostFull = "a".repeat(COLUMN_LENGTH - 1);
        return Stream.of(
                Arguments.of("missing", null, null),
                Arguments.of("empty", "", ""),
                Arguments.of("longest", longestAscii, longestAscii),
                Arguments.of("too long", longestAscii + "b", longestAscii),
                Arguments.of("longest with supplementary characters", longestSupplementary, longestSupplementary),
                Arguments.of("supplementary character at the limit",
                        almostFull + SUPPLEMENTARY_CHARACTER.repeat(2), almostFull + SUPPLEMENTARY_CHARACTER));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("userAgents")
    void createdAndRotatedTokensStoreAUserAgentThatFitsTheColumn(String description, String userAgent,
                                                                  String storedUserAgent) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (userAgent != null) {
            request.addHeader(HttpHeaders.USER_AGENT, userAgent);
        }
        User user = userRepository.findByEmail("johndoe@example.com").orElseThrow();

        String refreshToken = refreshTokenService.createRefreshToken(user, request);
        refreshTokenService.rotateRefreshToken(refreshToken, request);

        assertThat(storedUserAgents()).containsExactly(storedUserAgent, storedUserAgent);
    }

    @Test
    void longUserAgentDoesNotPreventLoginOrSessionRenewal() throws Exception {
        String userAgent = "Browser/" + "x".repeat(600);
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> login = client.send(post("/login", userAgent)
                    .header(HttpHeaders.CONTENT_TYPE, "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(CREDENTIALS)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).isEqualTo(200);

            String refreshCookie = login.headers().firstValue(HttpHeaders.SET_COOKIE).orElseThrow().split(";")[0];
            HttpResponse<String> renewal = client.send(post("/auth/refresh", userAgent)
                    .header(HttpHeaders.COOKIE, refreshCookie)
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(renewal.statusCode()).isEqualTo(200);
        }

        String storedUserAgent = userAgent.substring(0, COLUMN_LENGTH);
        assertThat(storedUserAgents()).containsExactly(storedUserAgent, storedUserAgent);
    }

    private HttpRequest.Builder post(String path, String userAgent) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.ORIGIN, TrustedFrontend.PRODUCTION.origin())
                .header(HttpHeaders.USER_AGENT, userAgent);
    }

    private List<String> storedUserAgents() {
        return jdbcTemplate.queryForList("SELECT user_agent FROM refresh_token ORDER BY id_refresh_token",
                String.class);
    }
}
