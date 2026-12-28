package pl.barbershopproject.barbershop.integration.auth;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenRepository;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserSecurityHttpIntegrationTest extends BaseIntegrationTest {
    // No cookie jar or redirects. Each request sends only the credential under test.
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final String ORIGIN = TrustedFrontend.PRODUCTION.origin();
    private static final String OFFER = """
            {"kind":"HTTP security test","cost":99.99}
            """;
    private static final String LOGIN = """
            {"email":"admin@test.com","password":"test1234"}
            """;

    @LocalServerPort private int port;
    @Autowired private OfferRepository offers;
    @Autowired private RefreshTokenRepository refreshTokens;
    @Autowired private ObjectMapper json;

    @AfterAll
    static void closeClient() {
        CLIENT.close();
    }

    @Test
    void pendingOAuthSessionDoesNotAuthorizeReadsOrWrites() throws Exception {
        var redirect = send(request("/oauth2/authorization/github"));
        assertThat(redirect.statusCode()).isEqualTo(302);
        String session = cookie(redirect, "JSESSIONID");
        var denied = send(post("/oauth2/authorization/google", "").header("Cookie", session));
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.headers().firstValue("Location")).isEmpty();
        assertNoApiAccess(session);
    }

    @Test
    void activeRefreshCookieCannotAuthorizeApiOrBeChangedByRejectedRequests() throws Exception {
        var login = login(LOGIN);
        String refresh = cookie(login, "refresh_token");
        assertNoApiAccess(refresh);
        long before = refreshTokens.count();
        for (String path : new String[]{"/auth/refresh", "/auth/%72efresh", "/auth/logout", "/auth/%6Cogout"}) {
            var rejected = send(post(path, "").header("Cookie", refresh));
            assertThat(rejected.statusCode()).as(path).isEqualTo(403);
            assertThat(rejected.headers().allValues("Set-Cookie")).isEmpty();
        }
        assertThat(refreshTokens.count()).isEqualTo(before);
        var rotated = send(post("/auth/refresh", "").header("Cookie", refresh).header("Origin", ORIGIN));
        assertThat(rotated.statusCode()).isEqualTo(200);
        assertThat(refreshTokens.count()).isEqualTo(before + 1);
    }

    private void assertNoApiAccess(String credential) throws Exception {
        long before = offers.count();
        assertThat(send(request("/users/me").header("Cookie", credential)).statusCode()).isEqualTo(401);
        assertThat(send(post("/offers", OFFER).header("Cookie", credential)).statusCode()).isEqualTo(401);
        assertThat(offers.count()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login", "/%6Cogin", "/login?next=home", "/reg%69ster", "/login/email-code/%76erify"})
    void controllerPathsRequireTrustedSourceBeforeBodyProcessing(String path) throws Exception {
        long before = refreshTokens.count();
        var response = send(post(path, LOGIN));
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(refreshTokens.count()).isEqualTo(before);
    }

    @Test
    void nonCanonicalPathsDoNotIssueCredentialsOrCreateOffers() throws Exception {
        long tokensBefore = refreshTokens.count();
        long offersBefore = offers.count();
        for (String suffix : new String[]{"/", "//", ";param=test", "%2F"}) {
            var response = send(post("/login" + suffix, LOGIN));
            assertThat(response.statusCode()).as(suffix).isIn(400, 401, 403, 404, 405);
            assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(send(post("/offers" + suffix, OFFER)).statusCode()).as(suffix).isIn(400, 401, 403, 404, 405);
        }
        assertThat(refreshTokens.count()).isEqualTo(tokensBefore);
        assertThat(offers.count()).isEqualTo(offersBefore);
    }

    @Test
    void bearerRolesApplyToCanonicalAndEncodedOfferPaths() throws Exception {
        String user = bearer(login("""
                {"email":"johndoe@example.com","password":"test1234"}
                """));
        String admin = bearer(login(LOGIN));
        long before = offers.count();
        assertThat(send(request("/users/me").header("Authorization", user)).statusCode()).isEqualTo(200);
        for (String path : new String[]{"/offers", "/%6Fffers", "/offers?source=test"}) {
            assertThat(send(post(path, OFFER)).statusCode()).as(path).isEqualTo(401);
            assertThat(send(post(path, OFFER).header("Authorization", user)).statusCode()).as(path).isEqualTo(403);
        }
        assertThat(offers.count()).isEqualTo(before);
        assertThat(send(post("/%6Fffers", OFFER).header("Authorization", admin)).statusCode()).isEqualTo(201);
        assertThat(offers.count()).isEqualTo(before + 1);
    }

    @Test
    void bookingEndpointsDocumentTheHorizonAsABadRequest() throws Exception {
        var response = send(request("/v3/api-docs"));
        assertThat(response.statusCode()).isEqualTo(200);
        var paths = json.readTree(response.body()).path("paths");
        for (String endpoint : java.util.List.of(
                "get /appointments/availability", "get /appointments/availability/monthly",
                "post /orders", "post /guestorders", "put /orders/{idOrder}", "put /guestorders/{idGuestOrder}",
                "get /admin/appointments/availability", "post /admin/appointments",
                "get /admin/appointments/{type}/{id}/reschedule/availability",
                "post /admin/appointments/{type}/{id}/reschedule")) {
            String[] parts = endpoint.split(" ");
            var badRequest = paths.path(parts[1]).path(parts[0]).path("responses").path("400");
            assertThat(badRequest.path("description").asString()).as(endpoint)
                    .contains("December 31", "next year", "Europe/Warsaw");
        }
    }

    @Test
    void openApiAndSwaggerResourcesRemainPublicWhenEnabled() throws Exception {
        var docs = send(request("/v3/api-docs"));
        assertThat(docs.statusCode()).isEqualTo(200);
        assertThat(json.readTree(docs.body()).path("paths").has("/stripe/webhook")).isTrue();
        assertThat(send(request("/swagger-ui.html")).statusCode()).isEqualTo(302);
        assertThat(send(request("/swagger-ui/index.html")).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> login(String body) throws IOException, InterruptedException {
        var response = send(post("/login", body).header("Origin", ORIGIN));
        assertThat(response.statusCode()).isEqualTo(200);
        return response;
    }

    private String bearer(HttpResponse<String> response) {
        return "Bearer " + json.readTree(response.body()).get("accessToken").asString();
    }

    private static String cookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .flatMap(value -> HttpCookie.parse(value).stream())
                .filter(cookie -> name.equals(cookie.getName()))
                .map(cookie -> name + "=" + cookie.getValue())
                .findFirst().orElseThrow();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30));
    }

    private HttpRequest.Builder post(String path, String body) {
        return request(path).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private static HttpResponse<String> send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
