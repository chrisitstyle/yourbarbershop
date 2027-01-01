package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Checks that the generated OpenAPI document describes groups, parameters, media types and errors precisely. */
class OpenApiDocumentationIntegrationTest extends BaseIntegrationTest {

    private static final Set<String> TEXT_OPERATIONS = Set.of(
            "POST /forgot-password", "POST /login/email-code/request", "POST /reset-password", "POST /stripe/webhook");
    private static final Set<String> SUCCESSES_WITHOUT_CONTENT = Set.of(
            "DELETE /guestorders/{idGuestOrder} 204", "DELETE /offers/{idOffer} 204", "DELETE /orders/{idOrder} 204",
            "DELETE /users/{idUser} 204", "GET /admin/appointments/calendar/stream 204", "POST /auth/logout 204",
            "POST /admin/checkout-incidents/{id}/confirm-absence 200", "POST /send-email 200");

    private JsonNode document;
    private final Map<String, JsonNode> operations = new TreeMap<>();

    @BeforeEach
    void loadDocument(@Autowired WebApplicationContext context, @Autowired ObjectMapper objectMapper) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        document = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsByteArray());
        for (String path : document.get("paths").propertyNames()) {
            JsonNode pathItem = document.get("paths").get(path);
            for (String method : pathItem.propertyNames()) {
                operations.put(method.toUpperCase(Locale.ROOT) + " " + path, pathItem.get(method));
            }
        }
        assertThat(operations).hasSize(57);
    }

    @Test
    void everyOperationBelongsToOneDescribedGroup() {
        Map<String, String> descriptions = new TreeMap<>();
        for (JsonNode tag : document.get("tags")) {
            descriptions.put(tag.get("name").asString(), tag.path("description").asString(""));
        }

        assertThat(descriptions).hasSize(document.get("tags").size());
        assertThat(descriptions).allSatisfy((name, description) -> assertThat(description).as(name).isNotBlank());
        operations.forEach((operation, details) -> {
            assertThat(details.path("tags").size()).as(operation).isEqualTo(1);
            assertThat(descriptions).as(operation).containsKey(details.at("/tags/0").asString());
        });
    }

    @Test
    void everyParameterHasADescription() {
        operations.forEach((operation, details) -> {
            for (JsonNode parameter : details.path("parameters")) {
                assertThat(parameter.path("description").asString(""))
                        .as("%s: %s", operation, parameter.get("name")).isNotBlank();
            }
        });
    }

    @Test
    void successfulResponsesDeclareTheirActualMediaType() {
        Set<String> withoutContent = new TreeSet<>();
        operations.forEach((operation, details) -> {
            JsonNode responses = details.get("responses");
            for (String status : responses.propertyNames()) {
                if (!status.startsWith("2")) {
                    continue;
                }
                JsonNode content = responses.get(status).path("content");
                if (content.isEmpty()) {
                    withoutContent.add(operation + " " + status);
                } else {
                    assertThat(content.propertyNames()).as(operation).containsExactly(successMediaType(operation));
                }
            }
        });

        assertThat(withoutContent).containsExactlyInAnyOrderElementsOf(SUCCESSES_WITHOUT_CONTENT);
    }

    @Test
    void everyErrorBodyHasExamplesWithTheStatusOfTheResponse() {
        OpenApiSchemaValidator validator = new OpenApiSchemaValidator(document);
        operations.forEach((operation, details) -> {
            JsonNode responses = details.get("responses");
            for (String status : responses.propertyNames()) {
                if (status.startsWith("2")) {
                    continue;
                }
                for (JsonNode content : resolve(responses.get(status)).path("content")) {
                    String location = operation + " " + status;
                    assertThat(content.path("examples").isEmpty()).as(location).isFalse();
                    for (JsonNode example : content.get("examples")) {
                        JsonNode body = example.get("value");
                        assertThat(validator.validate(body, content.get("schema"), location)).isEmpty();
                        assertStatus(body, HttpStatus.valueOf(Integer.parseInt(status)), location);
                    }
                }
            }
        });
    }

    @Test
    void cancellationExamplesMatchTheRefundStateAndReservationType() {
        for (String path : Set.of("/admin/orders/{orderId}/cancel", "/admin/guest-orders/{guestOrderId}/cancel")) {
            JsonNode responses = operations.get("POST " + path).get("responses");
            String reservationType = path.contains("guest") ? "GUEST" : "REGISTERED";

            for (JsonNode example : responses.at("/200/content").get("application/json").get("examples")) {
                assertThat(example.at("/value/reservationType").asString()).isEqualTo(reservationType);
                assertThat(example.at("/value/refund/status").asString("SUCCEEDED")).isEqualTo("SUCCEEDED");
            }
            for (JsonNode example : responses.at("/202/content").get("application/json").get("examples")) {
                assertThat(example.at("/value/reservationType").asString()).isEqualTo(reservationType);
                assertThat(example.at("/value/refund/status").asString("")).isEqualTo("PENDING");
            }
        }
    }

    /** Field maps, violation lists and plain text do not repeat the status. */
    private static void assertStatus(JsonNode body, HttpStatus status, String location) {
        JsonNode bodyStatus = body.path("status");
        if (bodyStatus.isNumber()) {
            assertThat(bodyStatus.asInt()).as(location).isEqualTo(status.value());
        } else if (bodyStatus.isString()) {
            assertThat(bodyStatus.asString()).as(location).isEqualTo(status.name());
        }
    }

    private static String successMediaType(String operation) {
        if (operation.endsWith("/calendar/stream")) {
            return "text/event-stream";
        }
        return TEXT_OPERATIONS.contains(operation) ? "text/plain" : "application/json";
    }

    private JsonNode resolve(JsonNode response) {
        return response.has("$ref") ? document.at(response.get("$ref").asString().substring(1)) : response;
    }
}
