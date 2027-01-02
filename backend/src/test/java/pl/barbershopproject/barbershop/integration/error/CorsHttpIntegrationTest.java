package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarStreamService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ANONYMOUS;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.INVALID_JWT;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;
import static pl.barbershopproject.barbershop.integration.error.HttpApiClient.TRUSTED_ORIGIN;

/**
 * Checks the complete CORS policy over HTTP. A response header that is sent but not listed in
 * {@code Access-Control-Expose-Headers} cannot be read by JavaScript of the trusted frontend.
 */
class CorsHttpIntegrationTest extends BaseIntegrationTest {

    private static final String INCIDENTS = "/admin/checkout-incidents";
    private static final String STREAM = "/admin/appointments/calendar/stream";
    private static final String TOTAL_COUNT = "X-Total-Count";
    private static final String EXPOSED_HEADERS = "X-Total-Count, Retry-After";
    private static final String CORS_HEADER_PREFIX = "access-control-";
    private static final Map<String, String> NO_ORIGIN = Map.of(HttpHeaders.ORIGIN, "");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private AppointmentCalendarStreamService streamService;

    private HttpApiClient client;

    @BeforeEach
    void openClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void trustedFrontendCanReadTheTotalCount() throws Exception {
        HttpResponse<String> response = client.send("GET", INCIDENTS, ADMIN, null, Map.of());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues(TOTAL_COUNT)).containsExactly("0");
        assertTrustedCorsResponse(response);
    }

    @Test
    void trustedFrontendCanReadWhenToRetryALimitedRequest() throws Exception {
        HttpResponse<String> response = exceedLoginLimit(Map.of());

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().allValues(HttpHeaders.RETRY_AFTER)).hasSize(1);
        assertThat(response.headers().firstValueAsLong(HttpHeaders.RETRY_AFTER).orElseThrow()).isBetween(1L, 300L);
        assertTrustedCorsResponse(response);
    }

    /** The stream limit does not know when a slot becomes free, so there is no value to read. */
    @Test
    void exhaustedStreamLimitHasNoRetryAfter() throws Exception {
        doReturn(null).when(streamService).open(anyLong(), any());

        HttpResponse<String> response = client.send("GET", STREAM, ADMIN, null, Map.of());

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.body()).isEmpty();
        assertThat(response.headers().firstValue(HttpHeaders.RETRY_AFTER)).isEmpty();
        assertTrustedCorsResponse(response);
    }

    /** The headers describe the response itself, so they do not depend on CORS. */
    @Test
    void requestsWithoutAnOriginGetTheHeadersWithoutCors() throws Exception {
        HttpResponse<String> incidents = client.send("GET", INCIDENTS, ADMIN, null, NO_ORIGIN);
        HttpResponse<String> limited = exceedLoginLimit(
                Map.of(HttpHeaders.ORIGIN, "", HttpHeaders.REFERER, TRUSTED_ORIGIN + "/login"));

        assertThat(incidents.statusCode()).isEqualTo(200);
        assertThat(incidents.headers().firstValue(TOTAL_COUNT)).contains("0");
        assertThat(corsHeaders(incidents)).isEmpty();
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue(HttpHeaders.RETRY_AFTER)).isPresent();
        assertThat(corsHeaders(limited)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com", "http://localhost:3000", "http://yourbarbershop.vercel.app",
            "https://yourbarbershop.vercel.app:8443", "https://preview.yourbarbershop.vercel.app", "null"})
    void untrustedOriginIsRejectedWithoutCorsHeaders(String origin) throws Exception {
        Map<String, String> headers = Map.of(HttpHeaders.ORIGIN, origin);

        for (HttpResponse<String> response : List.of(client.send("GET", INCIDENTS, ADMIN, null, headers),
                client.send("POST", "/login", ANONYMOUS, "{}", headers), preflight(INCIDENTS, origin, "GET"))) {
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(response.body()).isEqualTo("Invalid CORS request");
            assertThat(response.headers().firstValue(TOTAL_COUNT)).isEmpty();
            assertThat(corsHeaders(response)).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({INCIDENTS + ", GET", "/login, POST", "/orders/1, PUT", "/orders/1, DELETE", STREAM + ", GET"})
    void trustedPreflightKeepsThePolicy(String path, String method) throws Exception {
        HttpResponse<String> response = preflight(path, TRUSTED_ORIGIN, method);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEmpty();
        assertThat(corsHeaders(response)).isEqualTo(Map.of(
                "access-control-allow-origin", List.of(TRUSTED_ORIGIN),
                "access-control-allow-methods", List.of("GET,POST,PUT,DELETE,OPTIONS"),
                "access-control-allow-headers", List.of("authorization, idempotency-key"),
                "access-control-allow-credentials", List.of("true"),
                "access-control-expose-headers", List.of(EXPOSED_HEADERS),
                "access-control-max-age", List.of("3600")));
    }

    @Test
    void preflightForAnUnsupportedMethodIsRejected() throws Exception {
        HttpResponse<String> response = preflight(INCIDENTS, TRUSTED_ORIGIN, "PATCH");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEqualTo("Invalid CORS request");
        assertThat(corsHeaders(response)).isEmpty();
    }

    @Test
    void errorsUseTheSamePolicy() throws Exception {
        HttpResponse<String> missingToken = client.send("GET", INCIDENTS, ANONYMOUS, null, Map.of());
        HttpResponse<String> rejectedToken = client.send("GET", INCIDENTS, INVALID_JWT, null, Map.of());
        HttpResponse<String> missingRole = client.send("GET", INCIDENTS, USER, null, Map.of());
        HttpResponse<String> invalidPage = client.send("GET", INCIDENTS + "?page=-1", ADMIN, null, Map.of());
        HttpResponse<String> missingIncident = client.send("GET", INCIDENTS + "/999999", ADMIN, null, Map.of());

        assertThat(List.of(missingToken.statusCode(), rejectedToken.statusCode(), missingRole.statusCode(),
                invalidPage.statusCode(), missingIncident.statusCode())).containsExactly(401, 401, 403, 400, 404);
        for (HttpResponse<String> response : List.of(
                missingToken, rejectedToken, missingRole, invalidPage, missingIncident)) {
            assertThat(response.headers().firstValue(TOTAL_COUNT)).isEmpty();
            assertTrustedCorsResponse(response);
        }
    }

    @Test
    void credentialedLoginAndRefreshKeepTheirCookies() throws Exception {
        HttpResponse<String> login = client.send("POST", "/login", ANONYMOUS, """
                {"email":"admin@test.com","password":"test1234"}""", Map.of());
        assertThat(login.statusCode()).isEqualTo(200);
        String cookie = refreshCookie(login);
        assertTrustedCorsResponse(login);

        HttpResponse<String> refresh = client.send("POST", "/auth/refresh", ANONYMOUS, null,
                Map.of(HttpHeaders.COOKIE, cookie));
        assertThat(refresh.statusCode()).isEqualTo(200);
        assertThat(refreshCookie(refresh)).isNotEqualTo(cookie);
        assertTrustedCorsResponse(refresh);
    }

    /** The frontend does not use this header, so it stays unreadable to JavaScript. */
    @Test
    void locationIsSentButNotExposed() throws Exception {
        Long offerId = jdbc.queryForObject("SELECT MAX(id_offer) FROM offer", Long.class);
        HttpResponse<String> response = client.send("POST", "/admin/appointments", ADMIN, """
                {"offerId":%d,"start":"2026-02-05T10:00","sendConfirmation":false,
                 "customer":{"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700"}}
                """.formatted(offerId), Map.of("Idempotency-Key", "cors-location"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(response.headers().firstValue(HttpHeaders.LOCATION)).isPresent();
        assertTrustedCorsResponse(response);
    }

    /** Comparing all CORS headers also detects duplicates and headers exposed by accident. */
    private static void assertTrustedCorsResponse(HttpResponse<String> response) {
        assertThat(corsHeaders(response)).isEqualTo(Map.of(
                "access-control-allow-origin", List.of(TRUSTED_ORIGIN),
                "access-control-allow-credentials", List.of("true"),
                "access-control-expose-headers", List.of(EXPOSED_HEADERS)));
    }

    private static Map<String, List<String>> corsHeaders(HttpResponse<String> response) {
        Map<String, List<String>> corsHeaders = new HashMap<>();
        response.headers().map().forEach((name, values) -> {
            String lowerCaseName = name.toLowerCase(Locale.ROOT);
            if (lowerCaseName.startsWith(CORS_HEADER_PREFIX)) {
                corsHeaders.put(lowerCaseName, values);
            }
        });
        return corsHeaders;
    }

    private static String refreshCookie(HttpResponse<String> response) {
        return response.headers().allValues(HttpHeaders.SET_COOKIE).stream()
                .filter(cookie -> cookie.startsWith("refresh_token="))
                .map(cookie -> cookie.substring(0, cookie.indexOf(';')))
                .findFirst().orElseThrow();
    }

    private HttpResponse<String> preflight(String path, String origin, String method) throws Exception {
        return client.send("OPTIONS", path, ANONYMOUS, null, Map.of(HttpHeaders.ORIGIN, origin,
                HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method,
                HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization, idempotency-key"));
    }

    /** All attempts come from one address, so the sixth one exceeds the limit. */
    private HttpResponse<String> exceedLoginLimit(Map<String, String> headers) throws Exception {
        Map<String, String> requestHeaders = new HashMap<>(headers);
        requestHeaders.put("X-Forwarded-For", "203.0.113.20");
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(client.send("POST", "/login", ANONYMOUS, "{}", requestHeaders).statusCode()).isEqualTo(400);
        }
        return client.send("POST", "/login", ANONYMOUS, "{}", requestHeaders);
    }
}
