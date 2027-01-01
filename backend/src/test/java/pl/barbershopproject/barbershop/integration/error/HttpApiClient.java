package pl.barbershopproject.barbershop.integration.error;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Calls the running server over HTTP. Unlike MockMvc, this includes the servlet container's error dispatch.
 *
 * <p>Acts as the trusted reverse proxy of the integration-test profile. By default every request reports a new client
 * address, so request limits do not affect the result.</p>
 */
final class HttpApiClient implements AutoCloseable {

    static final String TRUSTED_ORIGIN = TrustedFrontend.PRODUCTION.origin();

    private static final AtomicInteger CLIENT_NUMBER = new AtomicInteger();

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;
    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    HttpApiClient(int port, JwtService jwtService, UserDetailsService userDetailsService) {
        this("localhost", port, jwtService, userDetailsService);
    }

    HttpApiClient(String host, int port, JwtService jwtService, UserDetailsService userDetailsService) {
        this.baseUrl = "http://" + host + ":" + port;
        this.jwtService = jwtService;
        this.userDetailsService = userDetailsService;
    }

    /** An empty header value omits the header, including the default trusted Origin. */
    HttpResponse<String> send(String method, String path, ClientCredential credential, String body,
                              Map<String, String> headers) throws IOException, InterruptedException {
        return client.send(request(method, path, credential, body, headers), HttpResponse.BodyHandlers.ofString());
    }

    /** Reads only the status, so an open event stream does not block the test. */
    int statusOf(String method, String path, ClientCredential credential, String body)
            throws IOException, InterruptedException {
        HttpResponse<InputStream> response = client.send(request(method, path, credential, body, Map.of()),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream ignored = response.body()) {
            return response.statusCode();
        }
    }

    @Override
    public void close() {
        client.shutdownNow();
    }

    /** Uses the address range 198.18.0.0/16, which is reserved for tests. */
    private static String nextClientAddress() {
        int clientNumber = CLIENT_NUMBER.incrementAndGet();
        return "198.18.%d.%d".formatted(clientNumber / 256, clientNumber % 256);
    }

    private HttpRequest request(String method, String path, ClientCredential credential, String body,
                                Map<String, String> headers) {
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .method(method, publisher)
                .header("X-Forwarded-For", nextClientAddress());
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        }
        Map<String, String> requestHeaders = new HashMap<>(Map.of(HttpHeaders.ORIGIN, TRUSTED_ORIGIN));
        requestHeaders.putAll(headers);
        requestHeaders.forEach((name, value) -> {
            if (!value.isEmpty()) {
                request.setHeader(name, value);
            }
        });
        switch (credential) {
            case ANONYMOUS -> {
                // No Authorization header.
            }
            case INVALID_JWT -> request.header(HttpHeaders.AUTHORIZATION, "Bearer invalid");
            case USER -> request.header(HttpHeaders.AUTHORIZATION, bearer("johndoe@example.com"));
            case ADMIN -> request.header(HttpHeaders.AUTHORIZATION, bearer("admin@test.com"));
        }
        return request.build();
    }

    private String bearer(String email) {
        UserPrincipal principal = (UserPrincipal) userDetailsService.loadUserByUsername(email);
        return "Bearer " + jwtService.generateAccessToken(principal);
    }
}
