package pl.barbershopproject.barbershop.integration;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import pl.barbershopproject.barbershop.annotation.RateLimited;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Compares documented access rules and headers with the security filter chain for every operation. */
class OpenApiSecurityContractIntegrationTest extends BaseIntegrationTest {

    private static final String TRUSTED_ORIGIN = "https://yourbarbershop.vercel.app";
    // Request counters outlive a test, so other tests must not share these client addresses.
    private static final String CLIENT_ADDRESS = "192.0.2.10";
    private static final String RATE_LIMITED_CLIENT_ADDRESS = "192.0.2.20";

    private static final String REFRESH = "POST /auth/refresh";
    private static final String CALENDAR_STREAM = "GET /admin/appointments/calendar/stream";

    private static final Set<String> PUBLIC_OPERATIONS = Set.of(
            "GET /offers", "GET /offers/{idOffer}",
            "GET /appointments/availability", "GET /appointments/availability/monthly",
            "POST /guestorders", "POST /stripe/webhook",
            "GET /payments/link/hold", "GET /payments/link/{token}/status", "POST /payments/link/{token}/checkout",
            "POST /register", "POST /login", "POST /login/email-code/request", "POST /login/email-code/verify",
            "POST /auth/logout", "POST /forgot-password", "POST /reset-password", REFRESH);

    private static final Set<String> SIGNED_IN_OPERATIONS = Set.of(
            "GET /users/me", "GET /users/{idUser}", "POST /orders");

    private static final Set<String> TRUSTED_ORIGIN_OPERATIONS = Set.of(
            "POST /register", "POST /login", "POST /login/email-code/verify", "POST /auth/logout", REFRESH);

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private MockMvc mockMvc;
    private JsonNode document;
    private Set<String> operations;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        document = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsByteArray());
        operations = operationsMatching(operation -> true);
    }

    @Test
    void documentsTheAccessLevelOfEveryOperation() {
        assertThat(operations).hasSize(57).containsAll(PUBLIC_OPERATIONS).containsAll(SIGNED_IN_OPERATIONS);
        for (String operation : operations) {
            JsonNode description = describe(operation);
            JsonNode security = description.has("security") ? description.get("security") : document.get("security");
            if (operation.equals(REFRESH)) {
                assertThat(security.toString()).isEqualTo("[{\"refreshCookie\":[]}]");
            } else if (PUBLIC_OPERATIONS.contains(operation)) {
                assertThat(security.isEmpty()).as(operation).isTrue();
            } else {
                assertThat(security.toString()).as(operation).isEqualTo("[{\"bearerAuth\":[]}]");
                assertThat(description.get("responses").has("401")).as(operation).isTrue();
                if (!SIGNED_IN_OPERATIONS.contains(operation)) {
                    assertThat(description.get("responses").has("403")).as(operation).isTrue();
                }
            }
        }
    }

    @Test
    void everyOperationEnforcesItsDocumentedAccessLevel() throws Exception {
        for (String operation : operations) {
            int anonymousStatus = send(operation, request -> request).getStatus();
            int customerStatus = send(operation, authenticatedCustomer()).getStatus();
            if (PUBLIC_OPERATIONS.contains(operation)) {
                if (operation.equals(REFRESH)) {
                    assertThat(anonymousStatus).isEqualTo(401);
                } else {
                    assertThat(anonymousStatus).as(operation).isNotIn(401, 403);
                }
            } else {
                assertThat(anonymousStatus).as(operation).isEqualTo(401);
                if (SIGNED_IN_OPERATIONS.contains(operation)) {
                    assertThat(customerStatus).as(operation).isNotEqualTo(401);
                } else {
                    assertThat(customerStatus).as(operation).isEqualTo(403);
                }
            }
        }
    }

    @Test
    void invalidBearerTokenIsRejectedEvenByPublicOperations() throws Exception {
        RequestPostProcessor invalidToken = request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer invalid");
            return request;
        };
        for (String operation : operations) {
            assertThat(send(operation, invalidToken).getStatus()).as(operation).isEqualTo(401);
        }
        assertThat(document.at("/info/description").asString())
                .contains("an invalid or expired token returns 401 even when the operation is public");
    }

    @Test
    void documentsTheTrustedSourceOnlyWhereItIsChecked() throws Exception {
        assertThat(operationsMatching(operation -> hasParameter(operation, HttpHeaders.ORIGIN)))
                .isEqualTo(operationsMatching(operation -> hasParameter(operation, HttpHeaders.REFERER)))
                .containsExactlyInAnyOrderElementsOf(TRUSTED_ORIGIN_OPERATIONS);

        for (String operation : TRUSTED_ORIGIN_OPERATIONS) {
            assertThat(describe(operation).at("/responses/403").isObject()).as(operation).isTrue();
            MockHttpServletRequestBuilder withoutSource = post(operation.substring("POST ".length()))
                    .contentType(MediaType.APPLICATION_JSON).content("{}");
            int expectedStatus = operation.equals(REFRESH) ? 401 : 403;
            assertThat(perform(withoutSource).getStatus()).as(operation).isEqualTo(expectedStatus);
        }
        assertThat(perform(post("/auth/refresh").cookie(new Cookie("refresh_token", "unknown"))).getStatus())
                .isEqualTo(403);
        assertThat(describe(REFRESH).get("description").asString()).contains("only when the cookie is sent");
    }

    @Test
    void documentsTheRefreshCookieLifecycle() throws Exception {
        MockHttpServletResponse login = perform(post("/login").header(HttpHeaders.ORIGIN, TRUSTED_ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"admin@test.com","password":"test1234"}
                        """));
        assertThat(login.getStatus()).isEqualTo(200);
        assertThat(login.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly", "Path=/auth", "Max-Age=");

        MockHttpServletResponse refresh = perform(post("/auth/refresh").header(HttpHeaders.ORIGIN, TRUSTED_ORIGIN)
                .cookie(login.getCookie("refresh_token")));
        assertThat(refresh.getStatus()).isEqualTo(200);
        assertThat(refresh.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly", "Path=/auth", "Max-Age=");

        MockHttpServletResponse logout = perform(post("/auth/logout").header(HttpHeaders.ORIGIN, TRUSTED_ORIGIN));
        assertThat(logout.getStatus()).isEqualTo(204);
        assertThat(logout.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");

        JsonNode logoutDescription = describe("POST /auth/logout");
        assertThat(logoutDescription.get("responses").propertyNames()).containsExactlyInAnyOrder("204", "401", "403");
        assertThat(parameter(logoutDescription, "refresh_token").path("required").asBoolean(false)).isFalse();
        assertThat(hasParameter(describe(REFRESH), "refresh_token")).isFalse();
        JsonNode cookieScheme = document.at("/components/securitySchemes/refreshCookie");
        assertThat(cookieScheme.get("type").asString()).isEqualTo("apiKey");
        assertThat(cookieScheme.get("in").asString()).isEqualTo("cookie");
        assertThat(cookieScheme.get("name").asString()).isEqualTo("refresh_token");
    }

    @Test
    void documentsResponseHeadersOnlyWhereTheyAreSent() {
        assertThat(operationsWithResponseHeader(HttpHeaders.SET_COOKIE))
                .containsExactlyInAnyOrderElementsOf(TRUSTED_ORIGIN_OPERATIONS);
        assertThat(operationsWithResponseHeader(HttpHeaders.LOCATION)).containsExactlyInAnyOrder(
                "POST /users", "POST /offers", "POST /orders", "POST /guestorders", "POST /admin/appointments");
        assertThat(operationsWithResponseHeader(HttpHeaders.CACHE_CONTROL)).containsExactlyInAnyOrder(
                "GET /payments/link/hold", "GET /payments/link/{token}/status",
                "GET /admin/appointments/calendar", "POST /admin/appointments/calendar/search",
                "GET /admin/appointments/calendar/{type}/{id}", "POST /admin/appointments",
                "GET /admin/appointments/availability", "POST /admin/appointments/customers/search",
                "GET /admin/appointments/{type}/{id}/reschedule/availability",
                "POST /admin/appointments/{type}/{id}/reschedule", CALENDAR_STREAM);
        assertThat(operationsWithResponseHeader("X-Total-Count")).containsExactly("GET /admin/checkout-incidents");
        for (JsonNode reference : document.get("paths").findValues("$ref")) {
            assertThat(document.at(reference.asString().substring(1)).isObject()).as(reference.asString()).isTrue();
        }
    }

    @Test
    void rateLimitIsDocumentedExactlyForAnnotatedHandlers() throws Exception {
        Set<String> limitedHandlers = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((mapping, handler) -> {
            if (handler.hasMethodAnnotation(RateLimited.class)) {
                String method = mapping.getMethodsCondition().getMethods().iterator().next().name();
                mapping.getPatternValues().forEach(path -> limitedHandlers.add(method + " " + path));
            }
        });

        assertThat(limitedHandlers).hasSize(6);
        assertThat(operationsWithResponseHeader(HttpHeaders.RETRY_AFTER)).isEqualTo(limitedHandlers);
        Set<String> tooManyRequestsOperations = new TreeSet<>(limitedHandlers);
        tooManyRequestsOperations.add(CALENDAR_STREAM);
        assertThat(operationsMatching(operation -> operation.get("responses").has("429")))
                .isEqualTo(tooManyRequestsOperations);

        for (String operation : limitedHandlers) {
            assertThat(describe(operation).at("/responses/429/content").propertyNames()).as(operation)
                    .containsExactly("text/plain");
        }

        // The fourth request exceeds the limit of three for this path.
        MockHttpServletResponse blocked = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            blocked = mockMvc.perform(post("/forgot-password").with(remoteAddress(RATE_LIMITED_CLIENT_ADDRESS))
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        }
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentType()).startsWith("text/plain");
        assertThat(Long.parseLong(Objects.requireNonNull(blocked.getHeader(HttpHeaders.RETRY_AFTER)))).isPositive();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST /orders", "POST /guestorders", "POST /admin/appointments",
            "POST /admin/appointments/{type}/{id}/reschedule"})
    void documentsIdempotencyRules(String operation) {
        JsonNode description = describe(operation);
        JsonNode key = parameter(description, "Idempotency-Key");

        assertThat(key.get("required").asBoolean()).isTrue();
        assertThat(key.get("description").asString()).contains("case-insensitive");
        assertThat(description.get("description").asString()).contains("does not expire", "Same key", "409");
        assertThat(description.get("responses").has("409")).isTrue();
    }

    @Test
    void documentsDistinctAdministratorReplayResults() {
        assertThat(describe("POST /admin/appointments").get("description").asString()).contains("current state");
        assertThat(describe("POST /admin/appointments/{type}/{id}/reschedule").get("description").asString())
                .contains("original response");
    }

    @Test
    void stripeSignatureIsRequired() throws Exception {
        assertThat(parameter(describe("POST /stripe/webhook"), "Stripe-Signature").get("required").asBoolean())
                .isTrue();
        assertThat(perform(post("/stripe/webhook").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .getStatus()).isEqualTo(400);
    }

    /** Sends an intentionally incomplete request, so that an authorized call cannot change any data. */
    private MockHttpServletResponse send(String operation, RequestPostProcessor caller) throws Exception {
        String[] methodAndPath = operation.split(" ");
        String path = methodAndPath[1].replace("{type}", "order").replaceAll("\\{[^}]+}", "999999");
        MockHttpServletRequestBuilder requestBuilder = request(HttpMethod.valueOf(methodAndPath[0]), path)
                .header(HttpHeaders.ORIGIN, TRUSTED_ORIGIN).with(caller);
        if (!methodAndPath[0].equals("GET")) {
            requestBuilder.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        return perform(requestBuilder);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder requestBuilder) throws Exception {
        return mockMvc.perform(requestBuilder.with(remoteAddress(CLIENT_ADDRESS))).andReturn().getResponse();
    }

    private static RequestPostProcessor remoteAddress(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private RequestPostProcessor authenticatedCustomer() {
        long customerId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id_user FROM user WHERE email = 'johndoe@example.com'", Long.class));
        UserPrincipal principal = new UserPrincipal(customerId, "johndoe@example.com", "", Role.USER);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private Set<String> operationsWithResponseHeader(String header) {
        return operationsMatching(operation -> operation.get("responses").valueStream()
                .anyMatch(response -> response.path("headers").has(header)));
    }

    private Set<String> operationsMatching(Predicate<JsonNode> condition) {
        Set<String> matching = new TreeSet<>();
        JsonNode paths = document.get("paths");
        for (String path : paths.propertyNames()) {
            for (String method : paths.get(path).propertyNames()) {
                if (condition.test(paths.get(path).get(method))) {
                    matching.add(HttpMethod.valueOf(method.toUpperCase(Locale.ROOT)) + " " + path);
                }
            }
        }
        return matching;
    }

    private JsonNode describe(String operation) {
        String[] methodAndPath = operation.split(" ");
        return document.get("paths").get(methodAndPath[1]).get(methodAndPath[0].toLowerCase(Locale.ROOT));
    }

    private static boolean hasParameter(JsonNode operation, String name) {
        return findParameters(operation, name).size() == 1;
    }

    private static JsonNode parameter(JsonNode operation, String name) {
        return findParameters(operation, name).getFirst();
    }

    private static List<JsonNode> findParameters(JsonNode operation, String name) {
        return operation.path("parameters").valueStream()
                .filter(parameter -> name.equals(parameter.get("name").asString())).toList();
    }
}
