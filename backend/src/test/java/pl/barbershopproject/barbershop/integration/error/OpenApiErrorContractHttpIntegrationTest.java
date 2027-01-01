package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.OpenApiSchemaValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Sends invalid requests to all 57 operations and compares every error response with its documentation. */
class OpenApiErrorContractHttpIntegrationTest extends BaseIntegrationTest {

    private static final String CALENDAR_STREAM = "GET /admin/appointments/calendar/stream";
    private static final String MISSING_ID = "999999";

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    private final Set<String> differences = new TreeSet<>();
    private HttpApiClient client;
    private JsonNode document;
    private ErrorResponseContract contract;

    @BeforeEach
    void loadDocument() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
        document = contract.document();
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"*/*", "application/json"})
    void invalidRequestsReceiveDocumentedErrors(String accept) throws Exception {
        int operationCount = 0;
        for (String path : document.get("paths").propertyNames()) {
            for (String method : document.get("paths").get(path).propertyNames()) {
                operationCount++;
                String operation = method.toUpperCase(Locale.ROOT) + " " + path;
                checkAccess(operation, accept);
                if (!operation.equals(CALENDAR_STREAM)) {
                    checkInvalidInput(operation, accept, document.get("paths").get(path).get(method));
                }
            }
        }

        assertThat(operationCount).isEqualTo(57);
        assertThat(differences).isEmpty();
    }

    /** springdoc copies the success schema to every response declared without its own content. */
    @Test
    void errorsNeverReuseTheSuccessSchemaAndTheirExamplesAreValid() {
        OpenApiSchemaValidator validator = new OpenApiSchemaValidator(document);
        for (String path : document.get("paths").propertyNames()) {
            for (String method : document.get("paths").get(path).propertyNames()) {
                JsonNode responses = document.get("paths").get(path).get(method).get("responses");
                Set<JsonNode> successSchemas = new HashSet<>();
                for (String status : responses.propertyNames()) {
                    if (status.startsWith("2")) {
                        responses.get(status).path("content").forEach(content -> successSchemas.add(content.path("schema")));
                    }
                }
                for (String status : responses.propertyNames()) {
                    if (status.startsWith("2")) {
                        continue;
                    }
                    String location = "%s %s %s".formatted(method, path, status);
                    JsonNode error = contract.resolve(responses.get(status));
                    assertThat(error.path("description").asString("")).as(location).isNotBlank();
                    for (JsonNode content : error.path("content")) {
                        assertThat(successSchemas).as(location).doesNotContain(content.get("schema"));
                        for (JsonNode example : content.path("examples")) {
                            assertThat(validator.validate(example.get("value"), content.get("schema"), location)).isEmpty();
                        }
                    }
                }
            }
        }
    }

    /** ErrorDTO ignores the Accept header. A successful response in an unsupported format is rejected. */
    @Test
    void unsupportedAcceptHeadersFollowTheGeneralDescription() throws Exception {
        contract.assertError(400, "GET /orders", "/orders?orderStatus=invalid", ClientCredential.ADMIN, null,
                Map.of(HttpHeaders.ACCEPT, "text/html"));
        contract.assertError(404, "GET /offers/{idOffer}", "/offers/" + MISSING_ID, ClientCredential.ANONYMOUS, null,
                Map.of(HttpHeaders.ACCEPT, "application/xml"));
        HttpResponse<String> xml = client.send("GET", "/offers", ClientCredential.ANONYMOUS, null,
                Map.of(HttpHeaders.ACCEPT, "application/xml"));
        HttpResponse<String> htmlForJson = client.send("GET", "/offers", ClientCredential.ANONYMOUS, null,
                Map.of(HttpHeaders.ACCEPT, "text/html"));

        assertThat(xml.statusCode()).isEqualTo(406);
        assertThat(xml.body()).isEmpty();
        assertThat(htmlForJson.statusCode()).isEqualTo(406);
        assertThat(document.at("/info/description").asString()).contains("406", "always returned as `application/json`", "Invalid CORS request");
    }

    private void checkAccess(String operation, String accept) throws Exception {
        for (ClientCredential credential : ClientCredential.values()) {
            if (credential != ClientCredential.ADMIN || !operation.equals(CALENDAR_STREAM)) {
                check(operation, MISSING_ID, "", credential, emptyBody(operation), headers(accept, "access-check"));
            }
        }
    }

    private void checkInvalidInput(String operation, String accept, JsonNode description) throws Exception {
        for (String identifier : new String[]{"abc", "0"}) {
            if (operation.contains("{")) {
                check(operation, identifier, "", ClientCredential.ADMIN, emptyBody(operation),
                        headers(accept, "invalid-path"));
            }
        }
        if (description.has("requestBody")) {
            check(operation, MISSING_ID, "", ClientCredential.ADMIN, "{", headers(accept, "malformed-json"));
            check(operation, MISSING_ID, "", ClientCredential.ADMIN, null, headers(accept, "missing-body"));
        }
        for (JsonNode parameter : description.path("parameters")) {
            String name = parameter.get("name").asString();
            if (parameter.get("in").asString().equals("query")) {
                check(operation, MISSING_ID, "?" + name + "=@@", ClientCredential.ADMIN, emptyBody(operation),
                        headers(accept, "invalid-query"));
            } else if (name.equals("Idempotency-Key")) {
                check(operation, MISSING_ID, "", ClientCredential.ADMIN, "{}", Map.of(HttpHeaders.ACCEPT, accept));
                check(operation, MISSING_ID, "", ClientCredential.ADMIN, "{}", headers(accept, " "));
            }
        }
    }

    private void check(String operation, String identifier, String query, ClientCredential credential,
                       String body, Map<String, String> headers) throws Exception {
        String[] parts = operation.split(" ");
        String path = parts[1].replace("{type}", "order").replace("{token}", "invalid")
                .replaceAll("\\{[^}]+}", identifier) + query;
        HttpResponse<String> response = client.send(parts[0], path, credential, body, headers);
        if (response.statusCode() >= 400) {
            differences.addAll(contract.differences(operation, response));
        }
    }

    private static String emptyBody(String operation) {
        return operation.startsWith("POST") || operation.startsWith("PUT") ? "{}" : null;
    }

    private static Map<String, String> headers(String accept, String idempotencyKey) {
        Map<String, String> headers = new HashMap<>();
        headers.put(HttpHeaders.ACCEPT, accept);
        headers.put("Idempotency-Key", idempotencyKey);
        return headers;
    }
}
