package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;

/** Checks over HTTP which requests share one request counter. */
class RateLimitHttpIntegrationTest extends BaseIntegrationTest {

    private static final String CLIENT_ADDRESS = "203.0.113.10";
    private static final String OTHER_CLIENT_ADDRESS = "203.0.113.11";
    private static final String INVALID_REQUEST = "{}";

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private StringRedisTemplate redis;

    private HttpApiClient client;

    @BeforeEach
    void openClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @ParameterizedTest(name = "{1} counts as {0}")
    @CsvSource({
            "/register,                 /%72egister,                  3, 3600",
            "/login,                    /%6Cogin,                     5, 300",
            "/login,                    /l%6fgin?next=home,           5, 300",
            "/login/email-code/request, /login/email-code/%72equest,  3, 900",
            "/login/email-code/verify,  /login/%65mail-code/verify,   5, 900",
            "/forgot-password,          /forgot%2Dpassword,           3, 900",
            "/reset-password,           /reset-passwor%64,            5, 900"
    })
    void encodedPathsShareTheEndpointCounter(String path, String encodedPath, int limit, long windowSeconds)
            throws Exception {
        for (int attempt = 1; attempt <= limit; attempt++) {
            String requestPath = attempt % 2 == 0 ? path : encodedPath;
            assertThat(send(requestPath, CLIENT_ADDRESS).statusCode()).as("Attempt %d", attempt).isEqualTo(400);
        }

        for (String blockedPath : new String[]{encodedPath, path}) {
            HttpResponse<String> blocked = send(blockedPath, CLIENT_ADDRESS);
            assertThat(blocked.statusCode()).as(blockedPath).isEqualTo(429);
            assertThat(blocked.headers().firstValue(HttpHeaders.CONTENT_TYPE)).contains("text/plain;charset=UTF-8");
            assertThat(blocked.headers().firstValueAsLong(HttpHeaders.RETRY_AFTER).orElseThrow())
                    .isBetween(windowSeconds - 10, windowSeconds);
        }

        String key = "rate_limit:" + CLIENT_ADDRESS + ":" + path;
        assertThat(redis.keys("rate_limit:*")).containsExactly(key);
        assertThat(redis.opsForValue().get(key)).isEqualTo(String.valueOf(limit + 2));
        assertRemainingTtl(redis, key, Duration.ofSeconds(windowSeconds));
    }

    @Test
    void otherEndpointsAndClientsKeepTheirOwnCounters() throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            send("/%6Cogin", CLIENT_ADDRESS);
        }

        assertThat(send("/login", CLIENT_ADDRESS).statusCode()).isEqualTo(429);
        assertThat(send("/login", OTHER_CLIENT_ADDRESS).statusCode()).isEqualTo(400);
        assertThat(send("/login/email-code/verify", CLIENT_ADDRESS).statusCode()).isEqualTo(400);
        assertThat(redis.keys("rate_limit:*")).containsExactlyInAnyOrder(
                "rate_limit:" + CLIENT_ADDRESS + ":/login",
                "rate_limit:" + OTHER_CLIENT_ADDRESS + ":/login",
                "rate_limit:" + CLIENT_ADDRESS + ":/login/email-code/verify");
    }

    private HttpResponse<String> send(String path, String clientAddress) throws Exception {
        return client.send("POST", path, ANONYMOUS, INVALID_REQUEST, Map.of("X-Forwarded-For", clientAddress));
    }
}
