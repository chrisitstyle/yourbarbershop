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
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;

/** Requires errors for unreadable parameters and roles to name neither the Java types nor the rejected value. */
class InvalidParameterHttpIntegrationTest extends BaseIntegrationTest {

    private static final String PARAMETER_MESSAGE = "Nieprawidłowa wartość parametru: ";
    private static final String UNREADABLE_VALUE_EXAMPLE = "Unreadable value";

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpApiClient client;

    @BeforeEach
    void createClient() {
        client = new HttpApiClient(port, jwtService, userDetailsService);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** The unsupported Accept header proves that the error is always JSON. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            GET    | /guestorders?orderStatus=nowe                                                        | orderStatus
            GET    | /guestorders?orderStatus=UNKNOWN                                                     | orderStatus
            GET    | /admin/refunds?status=UNKNOWN                                                        | status
            GET    | /admin/refunds?status=succeeded                                                      | status
            GET    | /admin/refunds?reservationId=abc                                                     | reservationId
            GET    | /admin/refunds?page=abc                                                              | page
            GET    | /admin/refunds?size=2147483648                                                       | size
            GET    | /admin/refunds/abc                                                                   | refundId
            GET    | /admin/checkout-incidents?paymentMethod=UNKNOWN                                      | paymentMethod
            GET    | /admin/checkout-incidents?paymentMethod=blik_online                                  | paymentMethod
            GET    | /admin/checkout-incidents?reservationId=abc                                          | reservationId
            GET    | /admin/checkout-incidents?page=abc                                                   | page
            GET    | /admin/checkout-incidents?size=abc                                                   | size
            GET    | /admin/checkout-incidents/abc                                                        | id
            POST   | /admin/checkout-incidents/abc/verify-session                                         | id
            POST   | /admin/checkout-incidents/abc/confirm-absence                                        | id
            GET    | /admin/payment-incidents/late-payments?paymentMethod=UNKNOWN                         | paymentMethod
            GET    | /admin/payment-incidents/late-payments?reservationType=UNKNOWN                       | reservationType
            GET    | /admin/payment-incidents/late-payments?handlingStatus=UNKNOWN                        | handlingStatus
            GET    | /admin/payment-incidents/late-payments?reservationId=abc                             | reservationId
            GET    | /admin/payment-incidents/late-payments?page=abc                                      | page
            GET    | /admin/payment-incidents/late-payments?size=abc                                      | size
            GET    | /admin/payment-incidents/late-payments/abc                                           | incidentId
            POST   | /admin/payment-incidents/late-payments/abc/refund                                    | incidentId
            GET    | /orders/abc                                                                          | idOrder
            GET    | /orders/99999999999999999999                                                         | idOrder
            DELETE | /orders/abc                                                                          | idOrder
            GET    | /guestorders/abc                                                                     | idGuestOrder
            DELETE | /guestorders/abc                                                                     | idGuestOrder
            GET    | /offers/abc                                                                          | idOffer
            DELETE | /offers/abc                                                                          | idOffer
            GET    | /users/abc                                                                           | idUser
            DELETE | /users/abc                                                                           | idUser
            POST   | /admin/orders/abc/cancel?expectedVersion=0                                           | orderId
            POST   | /admin/orders/1/cancel?expectedVersion=abc                                           | expectedVersion
            POST   | /admin/orders/1/cancel?expectedVersion=                                              | expectedVersion
            POST   | /admin/guest-orders/abc/cancel?expectedVersion=0                                     | guestOrderId
            POST   | /admin/guest-orders/1/cancel?expectedVersion=abc                                     | expectedVersion
            GET    | /admin/appointments/calendar?from=2026-02-30&to=2026-03-01                           | from
            GET    | /admin/appointments/calendar?from=2026-02-01&to=abc                                  | to
            GET    | /admin/appointments/calendar/order/abc                                               | id
            GET    | /admin/appointments/availability?date=abc                                            | date
            GET    | /admin/appointments/availability?date=2026-02-05&offerId=abc                         | offerId
            GET    | /admin/appointments/availability?date=2026-02-05&includeNext=maybe                   | includeNext
            GET    | /admin/appointments/order/abc/reschedule/availability?date=2026-02-05                | id
            GET    | /admin/appointments/order/1/reschedule/availability?date=abc                         | date
            GET    | /admin/appointments/order/1/reschedule/availability?from=abc&to=2026-02-05           | from
            GET    | /admin/appointments/order/1/reschedule/availability?from=2026-02-05&to=abc           | to
            GET    | /admin/appointments/order/1/reschedule/availability?date=2026-02-05&includeNext=maybe | includeNext
            POST   | /admin/appointments/guest-order/abc/reschedule                                       | id
            GET    | /appointments/availability?offerId=abc&date=2026-02-05                               | offerId
            GET    | /appointments/availability?offerId=1&date=abc                                        | date
            GET    | /appointments/availability/monthly?offerId=abc&month=2026-02                         | offerId
            GET    | /appointments/availability/monthly?offerId=1&month=2026-13                           | month
            GET    | /appointments/availability/monthly?offerId=1&month=2026-02&includeNext=maybe         | includeNext
            """)
    void unreadableParameterIsNamedWithoutItsValue(String method, String path, String parameterName) throws Exception {
        String body = method.equals("POST") ? "{}" : null;

        assertBadRequest(PARAMETER_MESSAGE + parameterName,
                client.send(method, path, ADMIN, body, Map.of(HttpHeaders.ACCEPT, "text/html")));
    }

    /** These operations read the request body before the identifier. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            /orders/abc      | idOrder      | {"visitDate":"2026-02-05T10:00:00","expectedVersion":0}
            /guestorders/abc | idGuestOrder | {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","visitDate":"2026-02-05T10:00:00","expectedVersion":0}
            /offers/abc      | idOffer      | {"kind":"Strzyżenie","cost":50}
            /users/abc       | idUser       | {"firstname":"Anna","lastname":"Nowak","email":"anna@example.com"}
            """)
    void unreadableIdentifierOfUpdatedResourceIsNamed(String path, String parameterName, String body) throws Exception {
        assertBadRequest(PARAMETER_MESSAGE + parameterName, client.send("PUT", path, ADMIN, body, Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/guestorders?orderStatus=NOWE", "/guestorders?orderStatus=%20NOWE%20", "/guestorders?orderStatus=",
            "/admin/refunds?status=SUCCEEDED&reservationId=1&page=0&size=20", "/admin/refunds?status=&reservationId=",
            "/admin/checkout-incidents?paymentMethod=BLIK_ONLINE", "/admin/checkout-incidents?paymentMethod=&page=",
            "/admin/payment-incidents/late-payments?paymentMethod=KARTA_ONLINE&reservationType=ORDER&handlingStatus=RESOLVED",
            "/admin/payment-incidents/late-payments?paymentMethod=&reservationType=&handlingStatus=&reservationId=",
            "/admin/appointments/availability?date=2026-02-05&includeNext=no",
            "/admin/appointments/availability?date=2026-02-05&offerId=&includeNext="
    })
    void readableAndEmptyOptionalParametersAreAccepted(String path) throws Exception {
        assertThat(client.send("GET", path, ADMIN, null, Map.of()).statusCode()).isEqualTo(200);
    }

    @Test
    void missingRequiredParameterKeepsTheStandardError() throws Exception {
        HttpResponse<String> response = client.send("POST", "/admin/orders/1/cancel", ADMIN, null, Map.of());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body()).propertyNames())
                .containsExactlyInAnyOrder("timestamp", "status", "error");
    }

    @Test
    void outOfRangeParameterKeepsTheListOfViolations() throws Exception {
        HttpResponse<String> response = client.send("GET", "/admin/checkout-incidents?page=-1", ADMIN, null, Map.of());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("""
                [{"fieldName":"page","errorMessage":"must be greater than or equal to 0"}]"""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MANAGER", "admin", " USER ", "pl.barbershopproject.barbershop.user.Role"})
    void unknownRoleReturnsTheAvailableRoles(String role) throws Exception {
        assertBadRequest("Dostępne role: [USER, ADMIN]", createUser(role));
    }

    @Test
    void blankRoleKeepsTheFieldErrorAndKnownRolesAreAccepted() throws Exception {
        HttpResponse<String> blankRole = createUser(" ");

        assertThat(blankRole.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(blankRole.body()).propertyNames()).containsExactly("role");
        assertThat(createUser("USER").statusCode()).isEqualTo(201);
        assertThat(createUser("ADMIN").statusCode()).isEqualTo(201);
    }

    /** Changing either message requires updating the API description. */
    @Test
    void documentedExamplesMatchTheSentMessages() throws Exception {
        JsonNode document = new ErrorResponseContract(client, objectMapper).document();

        assertBadRequest(exampleMessage(document, "/paths/~1admin~1checkout-incidents~1{id}/get/responses/400",
                UNREADABLE_VALUE_EXAMPLE), client.send("GET", "/admin/checkout-incidents/abc", ADMIN, null, Map.of()));
        assertBadRequest(exampleMessage(document, "/paths/~1users/post/responses/400", "Unknown role"),
                createUser("MANAGER"));
    }

    /** An example copied from another operation would name a parameter that does not exist here. */
    @Test
    void documentedExamplesNameParametersOfTheirOperations() throws Exception {
        ErrorResponseContract contract = new ErrorResponseContract(client, objectMapper);
        int checkedOperations = 0;

        for (Map.Entry<String, JsonNode> path : contract.document().path("paths").properties()) {
            for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
                JsonNode response = contract.resolve(operation.getValue().path("responses").path("400"));
                JsonNode example = response.path("content").path("application/json").path("examples")
                        .path(UNREADABLE_VALUE_EXAMPLE);
                if (!example.isMissingNode()) {
                    assertThat(example.path("value").path("message").asString(""))
                            .as("%s %s", operation.getKey(), path.getKey())
                            .isIn(expectedParameterMessages(operation.getValue()));
                    checkedOperations++;
                }
            }
        }

        assertThat(checkedOperations).isEqualTo(22);
    }

    /** Parameters documented as plain text accept any value, so their conversion never fails. */
    private static List<String> expectedParameterMessages(JsonNode operation) {
        return operation.path("parameters").valueStream()
                .filter(parameter -> !parameter.path("in").asString("").equals("header"))
                .filter(parameter -> {
                    JsonNode schema = parameter.path("schema");
                    return !schema.path("type").asString("").equals("string") || schema.has("enum") || schema.has("format");
                })
                .map(parameter -> PARAMETER_MESSAGE + parameter.path("name").asString(""))
                .toList();
    }

    private static String exampleMessage(JsonNode document, String responsePointer, String exampleName) {
        return document.at(responsePointer).path("content").path("application/json").path("examples")
                .path(exampleName).path("value").path("message").asString("");
    }

    private HttpResponse<String> createUser(String role) throws IOException, InterruptedException {
        return client.send("POST", "/users", ADMIN, """
                {"firstname":"Anna","lastname":"Nowak","email":"role-%d@example.com",
                 "password":"Secret password 123","role":"%s"}
                """.formatted(role.hashCode(), role), Map.of());
    }

    /** The exact message and field names leave no place for implementation details or the rejected value. */
    private void assertBadRequest(String expectedMessage, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue("application/json");
        JsonNode error = objectMapper.readTree(response.body());
        assertThat(error.path("message").asString("")).isEqualTo(expectedMessage);
        assertThat(error.path("status").asString("")).isEqualTo("BAD_REQUEST");
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("message", "status", "timestamp");
    }
}
