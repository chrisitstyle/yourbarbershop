package pl.barbershopproject.barbershop.config.openapi;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springframework.http.ProblemDetail;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.validation.Violation;

import java.util.List;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

/** Defines the error responses shared by several operations and the references used in annotations. */
public final class OpenApiErrorResponses {

    private static final String RESPONSES_PREFIX = "#/components/responses/";

    public static final String AUTHENTICATION_REQUIRED = RESPONSES_PREFIX + "AuthenticationRequired";
    public static final String INVALID_BEARER_TOKEN = RESPONSES_PREFIX + "InvalidBearerToken";
    public static final String ADMINISTRATOR_REQUIRED = RESPONSES_PREFIX + "AdministratorRequired";
    public static final String INVALID_PARAMETER = RESPONSES_PREFIX + "InvalidParameter";
    public static final String INVALID_OR_MISSING_PARAMETER = RESPONSES_PREFIX + "InvalidOrMissingParameter";
    public static final String INVALID_PARAMETER_OR_VIOLATION = RESPONSES_PREFIX + "InvalidParameterOrViolation";
    public static final String INVALID_PARAMETER_OR_PROBLEM = RESPONSES_PREFIX + "InvalidParameterOrProblem";
    public static final String INVALID_BODY = RESPONSES_PREFIX + "InvalidBody";
    public static final String INVALID_BODY_OR_VALUE = RESPONSES_PREFIX + "InvalidBodyOrValue";
    public static final String RESOURCE_NOT_FOUND = RESPONSES_PREFIX + "ResourceNotFound";
    public static final String RESOURCE_NOT_FOUND_PROBLEM = RESPONSES_PREFIX + "ResourceNotFoundProblem";
    public static final String EMAIL_ALREADY_USED = RESPONSES_PREFIX + "EmailAlreadyUsed";
    public static final String CHECKOUT_FAILURE = RESPONSES_PREFIX + "CheckoutFailure";
    public static final String UNEXPECTED_FAILURE = RESPONSES_PREFIX + "UnexpectedFailure";

    private static final String ERROR_DTO = "ErrorDTO";
    private static final String STANDARD_ERROR = "StandardError";
    private static final String FIELD_ERRORS = "FieldErrors";
    private static final String PROBLEM_DETAIL = "ProblemDetail";
    private static final String VIOLATION = "Violation";

    private OpenApiErrorResponses() {
    }

    /**
     * Registers the shared responses and the schemas they refer to.
     *
     * @param components document components to extend
     */
    public static void registerErrorResponses(Components components) {
        for (Class<?> schemaType : List.of(ErrorDTO.class, StandardError.class, FieldErrors.class, Violation.class,
                ProblemDetail.class)) {
            ModelConverters.getInstance(true).readAll(schemaType).forEach(components::addSchemas);
        }

        addResponse(components, AUTHENTICATION_REQUIRED, "The bearer token is missing, invalid or expired. "
                + "The body is empty if the token is missing", jsonContent(schemaReference(STANDARD_ERROR)));
        addResponse(components, INVALID_BEARER_TOKEN, "The optional bearer token is invalid or expired",
                jsonContent(schemaReference(STANDARD_ERROR)));
        addResponse(components, ADMINISTRATOR_REQUIRED, "The administrator role is required. The body is empty", null);

        addResponse(components, INVALID_PARAMETER, "A path or query parameter has an invalid value",
                jsonContent(schemaReference(ERROR_DTO)));
        addResponse(components, INVALID_OR_MISSING_PARAMETER,
                "A parameter has an invalid value (ErrorDTO) or a required one is missing (StandardError)",
                jsonContent(anyOf(schemaReference(ERROR_DTO), schemaReference(STANDARD_ERROR))));
        addResponse(components, INVALID_PARAMETER_OR_VIOLATION,
                "A parameter cannot be read (ErrorDTO) or is out of range (list of violations)",
                jsonContent(anyOf(violationListSchema(), schemaReference(ERROR_DTO))));
        addResponse(components, INVALID_PARAMETER_OR_PROBLEM,
                "ErrorDTO for a value that cannot be read or a rejected filter. Problem details for other invalid "
                        + "input",
                jsonContent(schemaReference(ERROR_DTO))
                        .addMediaType(APPLICATION_PROBLEM_JSON_VALUE, mediaType(schemaReference(PROBLEM_DETAIL))));
        addResponse(components, INVALID_BODY,
                "Invalid fields (map of messages), or a missing or malformed JSON body (StandardError)",
                jsonContent(anyOf(schemaReference(FIELD_ERRORS), schemaReference(STANDARD_ERROR))));
        addResponse(components, INVALID_BODY_OR_VALUE,
                "Invalid fields (map of messages), a rejected value (ErrorDTO), or a missing or malformed JSON body "
                        + "(StandardError)",
                jsonContent(anyOf(schemaReference(FIELD_ERRORS), schemaReference(ERROR_DTO),
                        schemaReference(STANDARD_ERROR))));

        addResponse(components, RESOURCE_NOT_FOUND, "The requested or referenced resource does not exist",
                jsonContent(schemaReference(ERROR_DTO)));
        addResponse(components, RESOURCE_NOT_FOUND_PROBLEM, "The requested resource does not exist",
                new Content().addMediaType(APPLICATION_PROBLEM_JSON_VALUE, mediaType(schemaReference(PROBLEM_DETAIL))));
        addResponse(components, EMAIL_ALREADY_USED, "The email address belongs to another account",
                jsonContent(schemaReference(ERROR_DTO)));

        addResponse(components, CHECKOUT_FAILURE, "Stripe Checkout could not be created. The booking may already be "
                + "saved. Retry it with the same Idempotency-Key", jsonContent(schemaReference(STANDARD_ERROR)));
        addResponse(components, UNEXPECTED_FAILURE, "The server or an external service failed",
                jsonContent(schemaReference(STANDARD_ERROR)));
    }

    private static void addResponse(Components components, String responseReference, String description,
                                    Content content) {
        components.addResponses(responseReference.substring(RESPONSES_PREFIX.length()),
                new ApiResponse().description(description).content(content));
    }

    private static Content jsonContent(Schema<?> schema) {
        return new Content().addMediaType(APPLICATION_JSON_VALUE, mediaType(schema));
    }

    private static MediaType mediaType(Schema<?> schema) {
        return new MediaType().schema(schema);
    }

    private static Schema<?> schemaReference(String schemaName) {
        return new Schema<>().$ref(Components.COMPONENTS_SCHEMAS_REF + schemaName);
    }

    private static Schema<?> violationListSchema() {
        return new ArraySchema().items(schemaReference(VIOLATION));
    }

    private static Schema<?> anyOf(Schema<?>... alternatives) {
        Schema<?> schema = new Schema<>();
        for (Schema<?> alternative : alternatives) {
            schema.addAnyOfItem(alternative);
        }
        return schema;
    }
}
