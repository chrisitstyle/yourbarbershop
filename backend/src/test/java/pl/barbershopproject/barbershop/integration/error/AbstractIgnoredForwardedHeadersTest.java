package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;

/** Checks over HTTP that a client cannot choose its address, scheme or host with forwarded headers. */
abstract class AbstractIgnoredForwardedHeadersTest extends BaseIntegrationTest {

    private static final String CREDENTIALS = "{\"email\":\"johndoe@example.com\",\"password\":\"test1234\"}";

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

    @ParameterizedTest
    @CsvSource({"127.0.0.1, 127.0.0.1", "[::1], 0:0:0:0:0:0:0:1"})
    void changingForwardedHeadersDoesNotAvoidTheLimit(String host, String clientAddress) throws Exception {
        try (HttpApiClient client = openClient(host)) {
            for (int attempt = 1; attempt <= 6; attempt++) {
                String claimedAddress = "203.0.113." + attempt;
                HttpResponse<String> response = client.send("POST", "/login", ANONYMOUS, "{}", Map.of(
                        "X-Forwarded-For", claimedAddress,
                        "Forwarded", "for=" + claimedAddress,
                        "X-Real-IP", claimedAddress));
                assertThat(response.statusCode()).as("Attempt %d", attempt).isEqualTo(attempt <= 5 ? 400 : 429);
            }
        }

        assertThat(redis.keys("rate_limit:*")).containsExactly("rate_limit:" + clientAddress + ":/login");
    }

    static Stream<String> forwardedAddresses() {
        return Stream.of(" ", ",", " , 203.0.113.1", "203.0.113.1", "not-an-address", "1".repeat(65),
                "1".repeat(5000));
    }

    @ParameterizedTest
    @MethodSource("forwardedAddresses")
    void loginStoresTheConnectionAddress(String forwardedAddress) throws Exception {
        try (HttpApiClient client = openClient("127.0.0.1")) {
            HttpResponse<String> response = client.send("POST", "/login", ANONYMOUS, CREDENTIALS,
                    Map.of("X-Forwarded-For", forwardedAddress));
            assertThat(response.statusCode()).isEqualTo(200);
        }

        assertThat(redis.keys("rate_limit:*")).containsExactly("rate_limit:127.0.0.1:/login");
        assertThat(jdbcTemplate.queryForList("SELECT ip_address FROM refresh_token", String.class))
                .containsExactly("127.0.0.1");
    }

    @Test
    void forwardedSchemeAndHostDoNotChangeGeneratedUrls() throws Exception {
        try (HttpApiClient client = openClient("127.0.0.1")) {
            HttpResponse<String> response = client.send("POST", "/offers", ADMIN,
                    "{\"kind\":\"Forwarded headers\",\"cost\":99.99}",
                    Map.of("X-Forwarded-Proto", "https", "X-Forwarded-Host", "attacker.example"));

            assertThat(response.statusCode()).isEqualTo(201);
            assertThat(response.headers().firstValue(HttpHeaders.LOCATION).orElseThrow())
                    .startsWith("http://127.0.0.1:" + port + "/offers/");
            assertThat(response.headers().firstValue("Strict-Transport-Security")).isEmpty();
        }
    }

    private HttpApiClient openClient(String host) {
        return new HttpApiClient(host, port, jwtService, userDetailsService);
    }
}
