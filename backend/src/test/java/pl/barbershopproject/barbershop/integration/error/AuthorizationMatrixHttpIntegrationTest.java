package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks over HTTP which of the 57 documented operations each kind of client can reach. */
class AuthorizationMatrixHttpIntegrationTest extends BaseIntegrationTest {

    private static final String REFRESH = "POST /auth/refresh";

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
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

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

    /** Identifiers of missing resources and empty bodies keep the calls free of side effects. */
    private int statusOf(String operation, ClientCredential credential) throws Exception {
        String[] parts = operation.split(" ");
        String path = parts[1].replace("{type}", "order").replace("{token}", "invalid")
                .replaceAll("\\{[^}]+}", "999999");
        String body = parts[0].equals("POST") || parts[0].equals("PUT") ? "{}" : null;
        return client.statusOf(parts[0], path, credential, body);
    }
}
