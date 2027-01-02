package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtProperties;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks over HTTP which of the 57 documented operations each kind of client can reach. */
class AuthorizationMatrixHttpIntegrationTest extends BaseIntegrationTest {

    private static final String REFRESH = "POST /auth/refresh";
    private static final String AUDIT_LOGS = "/admin/audit-logs";

    private static final Set<String> PUBLIC_OPERATIONS = Set.of(
            "GET /offers", "GET /offers/{idOffer}",
            "GET /appointments/availability", "GET /appointments/availability/monthly",
            "POST /guestorders", "POST /stripe/webhook",
            "GET /payments/link/hold", "GET /payments/link/{token}/status", "POST /payments/link/{token}/checkout",
            "POST /register", "POST /login", "POST /login/email-code/request", "POST /login/email-code/verify",
            "POST /auth/logout", "POST /forgot-password", "POST /reset-password");

    private static final Set<String> SIGNED_IN_OPERATIONS = Set.of(
            "GET /users/me", "GET /users/{idUser}", "POST /orders");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpApiClient client;
    private Set<String> operations;

    @BeforeEach
    void readOperations() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        JsonNode paths = objectMapper.readTree(client.send("GET", "/v3/api-docs", ClientCredential.ANONYMOUS,
                null, Map.of()).body()).get("paths");
        operations = new TreeSet<>();
        for (String path : paths.propertyNames()) {
            for (String method : paths.get(path).propertyNames()) {
                operations.add(method.toUpperCase(Locale.ROOT) + " " + path);
            }
        }
        assertThat(operations).hasSize(57).contains(REFRESH)
                .containsAll(PUBLIC_OPERATIONS).containsAll(SIGNED_IN_OPERATIONS);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void anonymousClientsReachOnlyPublicOperations() throws Exception {
        for (String operation : operations) {
            int status = statusOf(operation, ClientCredential.ANONYMOUS);
            if (PUBLIC_OPERATIONS.contains(operation)) {
                assertThat(status).as(operation).isNotIn(401, 403).isLessThan(500);
            } else {
                assertThat(status).as(operation).isEqualTo(401);
            }
        }
    }

    @Test
    void invalidJwtIsRejectedByEveryOperation() throws Exception {
        for (String operation : operations) {
            assertThat(statusOf(operation, ClientCredential.INVALID_JWT)).as(operation).isEqualTo(401);
        }
    }

    /** The token belongs to an administrator, so only its expiry explains the rejection. */
    @Test
    void expiredJwtIsRejectedByEveryOperation() throws Exception {
        Map<String, String> expiredToken = expiredAdministratorToken();

        for (String operation : operations) {
            HttpResponse<String> response = client.send(method(operation), path(operation),
                    ClientCredential.ANONYMOUS, body(operation), expiredToken);
            assertThat(response.statusCode()).as(operation).isEqualTo(401);
        }
    }

    @Test
    void customersCannotReachAdministratorOperations() throws Exception {
        for (String operation : operations) {
            int status = statusOf(operation, ClientCredential.USER);
            if (operation.equals(REFRESH)) {
                assertThat(status).as("Refresh ignores the bearer identity").isEqualTo(401);
            } else if (operation.equals("GET /users/{idUser}")) {
                assertThat(status).as("Customers can read only their own account").isEqualTo(403);
            } else if (PUBLIC_OPERATIONS.contains(operation) || SIGNED_IN_OPERATIONS.contains(operation)) {
                assertThat(status).as(operation).isNotIn(401, 403).isLessThan(500);
            } else {
                assertThat(status).as(operation).isEqualTo(403);
            }
        }
    }

    @Test
    void administratorsReachEveryOperation() throws Exception {
        for (String operation : operations) {
            int status = statusOf(operation, ClientCredential.ADMIN);
            if (operation.equals(REFRESH)) {
                assertThat(status).as("Refresh ignores the bearer identity").isEqualTo(401);
            } else {
                assertThat(status).as(operation).isNotIn(401, 403).isLessThan(500);
            }
        }
    }

    @Test
    void onlyAdministratorsReadAuditEntries() throws Exception {
        jdbc.update("""
                INSERT INTO audit_logs (actor_email, action, entity_type, entity_id)
                VALUES ('auditor@example.com', 'ORDER_UPDATED', 'ORDER', '42')
                """);

        HttpResponse<String> anonymous = readAuditLogs(ClientCredential.ANONYMOUS, Map.of());
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(anonymous.body()).isEmpty();

        for (HttpResponse<String> rejectedToken : List.of(readAuditLogs(ClientCredential.INVALID_JWT, Map.of()),
                readAuditLogs(ClientCredential.ANONYMOUS, expiredAdministratorToken()))) {
            assertThat(rejectedToken.statusCode()).isEqualTo(401);
            JsonNode error = objectMapper.readTree(rejectedToken.body());
            assertThat(error.propertyNames()).containsExactlyInAnyOrder("timestamp", "status", "error");
            assertThat(error.path("error").asString("")).isEqualTo("Unauthorized");
        }

        HttpResponse<String> customer = readAuditLogs(ClientCredential.USER, Map.of());
        assertThat(customer.statusCode()).isEqualTo(403);
        assertThat(customer.body()).isEmpty();

        HttpResponse<String> administrator = readAuditLogs(ClientCredential.ADMIN, Map.of());
        assertThat(administrator.statusCode()).isEqualTo(200);
        JsonNode entries = objectMapper.readTree(administrator.body());
        assertThat(entries.size()).isEqualTo(1);
        assertThat(entries.path(0).path("actorEmail").asString("")).isEqualTo("auditor@example.com");
        assertThat(entries.path(0).path("entityId").asString("")).isEqualTo("42");
    }

    private HttpResponse<String> readAuditLogs(ClientCredential credential, Map<String, String> headers)
            throws Exception {
        return client.send("GET", AUDIT_LOGS, credential, null, headers);
    }

    /** Signs the token with the application key at a time that makes it expire one second ago. */
    private Map<String, String> expiredAdministratorToken() {
        Instant issuedAt = clock.instant().minus(jwtProperties.accessTokenLifetime()).minusSeconds(1);
        JwtService pastJwtService = new JwtService(Clock.fixed(issuedAt, clock.getZone()), jwtProperties);
        UserPrincipal administrator = (UserPrincipal) userDetailsService.loadUserByUsername("admin@test.com");
        return Map.of(HttpHeaders.AUTHORIZATION, "Bearer " + pastJwtService.generateAccessToken(administrator));
    }

    private int statusOf(String operation, ClientCredential credential) throws Exception {
        return client.statusOf(method(operation), path(operation), credential, body(operation));
    }

    private static String method(String operation) {
        return operation.split(" ")[0];
    }

    /** Identifiers of missing resources keep the calls free of side effects. */
    private static String path(String operation) {
        return operation.split(" ")[1].replace("{type}", "order").replace("{token}", "invalid")
                .replaceAll("\\{[^}]+}", "999999");
    }

    /** An empty body keeps the calls free of side effects. */
    private static String body(String operation) {
        return method(operation).equals("POST") || method(operation).equals("PUT") ? "{}" : null;
    }
}
