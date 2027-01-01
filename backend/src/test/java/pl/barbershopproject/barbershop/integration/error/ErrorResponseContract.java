package pl.barbershopproject.barbershop.integration.error;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import pl.barbershopproject.barbershop.integration.OpenApiSchemaValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Compares error responses received over HTTP with the generated OpenAPI document. */
final class ErrorResponseContract {

    private final HttpApiClient client;
    private final JsonNode document;
    private final ObjectMapper objectMapper;

    /** Reads the document from the running server. */
    ErrorResponseContract(HttpApiClient client, ObjectMapper objectMapper) throws IOException, InterruptedException {
        this.client = client;
        this.objectMapper = objectMapper;
        this.document = objectMapper.readTree(client.send("GET", "/v3/api-docs", ClientCredential.ANONYMOUS,
                null, Map.of()).body());
    }

    JsonNode document() {
        return document;
    }

    /**
     * Sends a request and requires the given documented error.
     *
     * @param operation documented method and path template
     * @param path actual path with an optional query
     * @return response for further assertions
     */
    HttpResponse<String> assertError(int status, String operation, String path, ClientCredential credential,
                                     String body, Map<String, String> headers) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(operation.split(" ")[0], path, credential, body, headers);
        assertThat(response.statusCode()).as("%s: %s", operation, response.body()).isEqualTo(status);
        assertThat(differences(operation, response)).isEmpty();
        return response;
    }

    /**
     * An empty body is accepted for a response with content only if its description mentions the empty variant.
     *
     * @param operation documented method and path template, such as {@code GET /offers/{idOffer}}
     * @param response received error response
     * @return differences from the document, or an empty list for a documented response
     */
    List<String> differences(String operation, HttpResponse<String> response) {
        String label = "%s %d %s %s".formatted(operation, response.statusCode(),
                response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("-"), excerpt(response.body()));
        JsonNode documented = documentedResponse(operation, response.statusCode());
        if (documented.isMissingNode()) {
            return List.of(label + ": undocumented status");
        }

        List<String> differences = new ArrayList<>();
        for (String header : documented.path("headers").propertyNames()) {
            if (response.headers().firstValue(header).isEmpty()) {
                differences.add(label + ": missing header " + header);
            }
        }
        JsonNode content = documented.path("content");
        if (response.body().isEmpty()) {
            if (!content.isEmpty() && !mentionsEmptyBody(documented)) {
                differences.add(label + ": undocumented empty body");
            }
            return differences;
        }

        MediaType mediaType = response.headers().firstValue(HttpHeaders.CONTENT_TYPE)
                .map(MediaType::parseMediaType).orElse(MediaType.ALL);
        JsonNode schema = content.path(mediaType.getType() + "/" + mediaType.getSubtype()).path("schema");
        if (schema.isMissingNode()) {
            differences.add(label + ": undocumented media type");
        } else if (mediaType.getSubtype().endsWith("json")) {
            differences.addAll(new OpenApiSchemaValidator(document)
                    .validate(objectMapper.readTree(response.body()), schema, label));
        } else if (!schema.path("type").asString("").equals("string")) {
            differences.add(label + ": text without a string schema");
        }
        return differences;
    }

    /** @return documented response, or a missing node */
    private JsonNode documentedResponse(String operation, int status) {
        String[] parts = operation.split(" ");
        JsonNode response = document.path("paths").path(parts[1]).path(parts[0].toLowerCase(Locale.ROOT))
                .path("responses").path(Integer.toString(status));
        return resolve(response);
    }

    /** @return shared component of a reference, or the response itself */
    JsonNode resolve(JsonNode response) {
        return response.has("$ref") ? document.at(response.get("$ref").asString().substring(1)) : response;
    }

    private static boolean mentionsEmptyBody(JsonNode response) {
        return response.path("description").asString("").toLowerCase(Locale.ROOT).contains("empty");
    }

    private static String excerpt(String body) {
        return body.length() > 200 ? body.substring(0, 200) : body;
    }
}
