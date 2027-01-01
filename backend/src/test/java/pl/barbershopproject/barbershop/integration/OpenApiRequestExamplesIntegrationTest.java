package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Sends the documented request examples to the application, as a reader of the documentation would.
 *
 * <p>Only identifiers are replaced with those of test data. Online payment is replaced with cash so that no
 * request reaches Stripe.</p>
 */
class OpenApiRequestExamplesIntegrationTest extends BaseIntegrationTest {

    /**
     * Operation, expected status and a fragment of the response. Requests that need a secret or an existing incident
     * must fail on that condition, not on validation.
     */
    private static final List<String> EXPECTED_RESULTS = List.of(
            "POST /users|201|", "PUT /users/{idUser}|200|", "POST /offers|201|", "PUT /offers/{idOffer}|200|",
            "POST /orders|201|", "PUT /orders/{idOrder}|200|", "POST /guestorders|201|",
            "PUT /guestorders/{idGuestOrder}|200|", "POST /admin/appointments|201|",
            "POST /admin/appointments/{type}/{id}/reschedule|200|", "POST /admin/appointments/calendar/search|200|",
            "POST /admin/appointments/customers/search|200|", "POST /send-email|200|", "POST /register|200|",
            "POST /forgot-password|200|", "POST /login/email-code/request|200|",
            "POST /login|401|Nieprawidłowy email lub hasło",
            "POST /login/email-code/verify|401|Invalid or expired login code", "POST /reset-password|400|Invalid token",
            "POST /admin/checkout-incidents/{id}/verify-session|404|NOT_FOUND",
            "POST /admin/checkout-incidents/{id}/confirm-absence|404|NOT_FOUND");

    private static final String CUSTOMER_BOOKING = """
            {"idOffer":%d,"visitDate":"2026-02-05T10:00:00","paymentMethod":"GOTOWKA"}""";
    private static final String GUEST_BOOKING = """
            {"idOffer":%d,"visitDate":"2026-02-05T14:00:00","paymentMethod":"GOTOWKA","firstname":"Anna",\
            "lastname":"Nowak","phonenumber":"500600700","email":"anna.nowak@example.com"}""";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mockMvc;
    private JsonNode document;
    private long offerId;

    @BeforeEach
    void loadDocument() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        document = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsByteArray());
        offerId = queryForId("SELECT MAX(id_offer) FROM offer");
    }

    /** Only the raw Stripe event has no example, because it is valid only with the signature of Stripe. */
    @Test
    void everyRequestBodyIsChecked() {
        Set<String> operations = new TreeSet<>();
        for (String path : document.get("paths").propertyNames()) {
            for (String method : document.get("paths").get(path).propertyNames()) {
                if (document.get("paths").get(path).get(method).has("requestBody")) {
                    operations.add(method.toUpperCase(Locale.ROOT) + " " + path);
                }
            }
        }

        assertThat(operations.remove("POST /stripe/webhook")).isTrue();
        assertThat(EXPECTED_RESULTS).extracting(result -> result.split("\\|")[0])
                .containsExactlyInAnyOrderElementsOf(operations);
    }

    @ParameterizedTest
    @FieldSource("EXPECTED_RESULTS")
    void documentedRequestIsAccepted(String expectedResult) throws Exception {
        String[] expectation = expectedResult.split("\\|", -1);
        String operation = expectation[0];

        MockHttpServletResponse response = send(operation, actualPath(operation), exampleBody(operation));

        String body = response.getContentAsString();
        assertThat(response.getStatus()).as(body).isEqualTo(Integer.parseInt(expectation[1]));
        assertThat(body).contains(expectation[2]);
    }

    /** Creates the edited resource where the operation needs one. */
    private String actualPath(String operation) throws Exception {
        String path = operation.split(" ")[1];
        if (path.contains("{idOrder}") || path.contains("{type}")) {
            MockHttpServletResponse created = send("POST /orders", "/orders", CUSTOMER_BOOKING.formatted(offerId));
            assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
            String orderId = Long.toString(queryForId("SELECT MAX(id_order) FROM user_order"));
            return path.replace("{idOrder}", orderId).replace("{type}", "order").replace("{id}", orderId);
        }
        if (path.contains("{idGuestOrder}")) {
            MockHttpServletResponse created = send("POST /guestorders", "/guestorders",
                    GUEST_BOOKING.formatted(offerId));
            assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
            return "/guestorders/" + queryForId("SELECT MAX(id_guest_order) FROM guest_order");
        }
        return path.replace("{idOffer}", Long.toString(offerId)).replace("{id}", "999999")
                .replace("{idUser}", Long.toString(userId("johndoe@example.com")));
    }

    private String exampleBody(String operation) {
        String[] parts = operation.split(" ");
        JsonNode schema = document.get("paths").get(parts[1]).get(parts[0].toLowerCase(Locale.ROOT))
                .at("/requestBody/content").get(MediaType.APPLICATION_JSON_VALUE).get("schema");
        JsonNode example = example(schema, operation);
        if (example instanceof ObjectNode body) {
            replaceIfPresent(body, "idOffer", offerId);
            replaceIfPresent(body, "offerId", offerId);
            if (operation.equals("POST /orders") || operation.equals("POST /guestorders")) {
                body.put("paymentMethod", "GOTOWKA");
            }
        }
        return example.isString() ? example.asString() : example.toString();
    }

    private static void replaceIfPresent(ObjectNode body, String field, long value) {
        if (body.has(field)) {
            body.put(field, value);
        }
    }

    /** Builds the body like Swagger UI: an example of the whole object, or else the examples of its fields. */
    private JsonNode example(JsonNode schema, String location) {
        if (schema.has("$ref")) {
            return example(document.at(schema.get("$ref").asString().substring(1)), location);
        }
        if (schema.has("example")) {
            return schema.get("example").deepCopy();
        }
        assertThat(schema.has("properties")).as("%s has an example", location).isTrue();
        ObjectNode body = objectMapper.createObjectNode();
        for (String field : schema.get("properties").propertyNames()) {
            body.set(field, example(schema.get("properties").get(field), location + "." + field));
        }
        return body;
    }

    private MockHttpServletResponse send(String operation, String path, String body) throws Exception {
        return mockMvc.perform(request(HttpMethod.valueOf(operation.split(" ")[0]), path)
                        .with(operation.equals("POST /orders")
                                ? as("johndoe@example.com", Role.USER) : as("admin@test.com", Role.ADMIN))
                        .header(HttpHeaders.ORIGIN, TrustedFrontend.PRODUCTION.origin())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
    }

    private RequestPostProcessor as(String email, Role role) {
        UserPrincipal principal = new UserPrincipal(userId(email), email, "", role);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private long userId(String email) {
        return queryForId("SELECT id_user FROM user WHERE email = '%s'".formatted(email));
    }

    private long queryForId(String sql) {
        Long id = jdbc.queryForObject(sql, Long.class);
        assertThat(id).isNotNull();
        return id;
    }
}
