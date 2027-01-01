package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;

/** Checks over HTTP how forwarded headers from the trusted proxy of the integration-test profile are used. */
class TrustedProxyHttpIntegrationTest extends BaseIntegrationTest {

    private static final String CREDENTIALS = "{\"email\":\"johndoe@example.com\",\"password\":\"test1234\"}";
    private static final Map<String, String> PUBLIC_HTTPS_HOST = Map.of(
            "X-Forwarded-Proto", "https", "X-Forwarded-Host", "api.example.com");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private HttpApiClient client;

    @BeforeEach
    void openClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** The proxy appends the address it sees, so entries further left come from the client and are not used. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "203.0.113.7                     | 203.0.113.7",
            "198.51.100.1, 203.0.113.7       | 203.0.113.7",
            "not-an-address, 203.0.113.7     | 203.0.113.7",
            "203.0.113.7, 127.0.0.1          | 203.0.113.7",
            "2001:db8::7                     | 2001:db8::7",
            "198.51.100.1, 2001:db8::7, ::1  | 2001:db8::7"
    })
    void limitAndRefreshTokenUseTheSameClientAddress(String forwardedFor, String clientAddress) throws Exception {
        assertThat(login(forwardedFor).statusCode()).isEqualTo(200);

        assertThat(redis.keys("rate_limit:*")).containsExactly("rate_limit:" + clientAddress + ":/login");
        assertThat(jdbcTemplate.queryForList("SELECT ip_address FROM refresh_token", String.class))
                .containsExactly(clientAddress);
    }

    @Test
    void addressesClaimedByTheClientDoNotAvoidTheLimit() throws Exception {
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(login("198.51.100." + attempt + ", 203.0.113.7").statusCode()).isEqualTo(200);
        }

        assertThat(login("198.51.100.6, 203.0.113.7").statusCode()).isEqualTo(429);
        assertThat(login("198.51.100.6, 203.0.113.8").statusCode()).isEqualTo(200);
    }

    static Stream<Arguments> malformedForwardedAddresses() {
        return Stream.of(
                Arguments.of(" ", "127.0.0.1"),
                Arguments.of(",", "127.0.0.1"),
                Arguments.of("203.0.113.7,", "203.0.113.7"),
                Arguments.of("1".repeat(65), null),
                Arguments.of("1".repeat(5000), null));
    }

    /** A proxy that passes on the header unchanged must not cause a server error or a shortened address. */
    @ParameterizedTest
    @MethodSource("malformedForwardedAddresses")
    void malformedAddressesDoNotPreventLogin(String forwardedFor, String storedAddress) throws Exception {
        assertThat(login(forwardedFor).statusCode()).isEqualTo(200);

        assertThat(jdbcTemplate.queryForList("SELECT ip_address FROM refresh_token", String.class))
                .containsExactly(storedAddress);
    }

    @Test
    void forwardedSchemeAndHostAppearInGeneratedUrls() throws Exception {
        HttpResponse<String> offer = client.send("POST", "/offers", ADMIN,
                "{\"kind\":\"Trusted proxy\",\"cost\":99.99}", PUBLIC_HTTPS_HOST);
        assertThat(offer.statusCode()).isEqualTo(201);
        assertThat(offer.headers().firstValue(HttpHeaders.LOCATION).orElseThrow())
                .startsWith("https://api.example.com/offers/");
        assertThat(offer.headers().firstValue("Strict-Transport-Security")).isPresent();

        HttpResponse<String> authorization = client.send("GET", "/oauth2/authorization/github", ANONYMOUS, null,
                PUBLIC_HTTPS_HOST);
        assertThat(authorization.statusCode()).isEqualTo(302);
        String location = authorization.headers().firstValue(HttpHeaders.LOCATION).orElseThrow();
        assertThat(URLDecoder.decode(location, StandardCharsets.UTF_8))
                .contains("redirect_uri=https://api.example.com/login/oauth2/code/github");
        assertThat(authorization.headers().allValues(HttpHeaders.SET_COOKIE))
                .anyMatch(cookie -> cookie.startsWith("JSESSIONID=") && cookie.contains("Secure"));
    }

    private HttpResponse<String> login(String forwardedFor) throws Exception {
        return client.send("POST", "/login", ANONYMOUS, CREDENTIALS, Map.of("X-Forwarded-For", forwardedFor));
    }
}
