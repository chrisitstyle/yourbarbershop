package pl.barbershopproject.barbershop.config.openapi;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springframework.http.ProblemDetail;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.validation.Violation;

import java.util.List;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.EMAIL_ALREADY_REGISTERED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_APPOINTMENT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_EMAIL;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_GUEST_ORDER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_OFFER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_ORDER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_PAYMENT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_RESOURCE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_USER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.REJECTED_CAPTCHA;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_SERVER_ERROR;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_UNAUTHORIZED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_NUMBER;

/** Defines the error responses shared by several operations and the references used in annotations. */
public final class OpenApiErrorResponses {

    private static final String RESPONSES_PREFIX = "#/components/responses/";

    public static final String AUTHENTICATION_REQUIRED = RESPONSES_PREFIX + "AuthenticationRequired";
    public static final String INVALID_BEARER_TOKEN = RESPONSES_PREFIX + "InvalidBearerToken";
    public static final String ADMINISTRATOR_REQUIRED = RESPONSES_PREFIX + "AdministratorRequired";
    public static final String INVALID_PARAMETER = RESPONSES_PREFIX + "InvalidParameter";
    public static final String INVALID_OR_MISSING_PARAMETER = RESPONSES_PREFIX + "InvalidOrMissingParameter";
    public static final String INVALID_BODY = RESPONSES_PREFIX + "InvalidBody";
    public static final String INVALID_BODY_OR_CAPTCHA = RESPONSES_PREFIX + "InvalidBodyOrCaptcha";
    public static final String USER_NOT_FOUND = RESPONSES_PREFIX + "UserNotFound";
    public static final String ORDER_NOT_FOUND = RESPONSES_PREFIX + "OrderNotFound";
    public static final String GUEST_ORDER_NOT_FOUND = RESPONSES_PREFIX + "GuestOrderNotFound";
    public static final String OFFER_NOT_FOUND = RESPONSES_PREFIX + "OfferNotFound";
    public static final String APPOINTMENT_NOT_FOUND = RESPONSES_PREFIX + "AppointmentNotFound";
    public static final String PAYMENT_NOT_FOUND = RESPONSES_PREFIX + "PaymentNotFound";
    public static final String RESOURCE_NOT_FOUND = RESPONSES_PREFIX + "ResourceNotFound";
    public static final String EMAIL_ALREADY_USED = RESPONSES_PREFIX + "EmailAlreadyUsed";
    public static final String CHECKOUT_FAILURE = RESPONSES_PREFIX + "CheckoutFailure";
    public static final String UNEXPECTED_FAILURE = RESPONSES_PREFIX + "UnexpectedFailure";

    private static final String ERROR_DTO = "ErrorDTO";
    private static final String STANDARD_ERROR = "StandardError";
    private static final String FIELD_ERRORS = "FieldErrors";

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
                + "The body is empty if the token is missing", jsonContent(rejectedToken()));
        addResponse(components, INVALID_BEARER_TOKEN, "The optional bearer token is invalid or expired",
                jsonContent(rejectedToken()));
        addResponse(components, ADMINISTRATOR_REQUIRED, "The administrator role is required. The body is empty", null);

        addResponse(components, INVALID_PARAMETER, "A path or query parameter has an invalid value",
                jsonContent(mediaType(schemaReference(ERROR_DTO))
                        .addExamples("Unreadable value", example(UNREADABLE_NUMBER))));
        addResponse(components, INVALID_OR_MISSING_PARAMETER,
                "A parameter has an invalid value (ErrorDTO) or a required one is missing (StandardError)",
                jsonContent(mediaType(anyOf(schemaReference(ERROR_DTO), schemaReference(STANDARD_ERROR)))
                        .addExamples("Unreadable value", example(UNREADABLE_NUMBER))
                        .addExamples("Missing parameter", example(STANDARD_BAD_REQUEST))));
        addResponse(components, INVALID_BODY,
                "Invalid fields (map of messages), or a missing or malformed JSON body (StandardError)",
                jsonContent(mediaType(anyOf(schemaReference(FIELD_ERRORS), schemaReference(STANDARD_ERROR)))
                        .addExamples("Invalid fields", example(MISSING_EMAIL))
                        .addExamples("Malformed JSON", example(STANDARD_BAD_REQUEST))));
        addResponse(components, INVALID_BODY_OR_CAPTCHA,
                "Invalid fields (map of messages), a rejected CAPTCHA (ErrorDTO), or a missing or malformed JSON body "
                        + "(StandardError)",
                jsonContent(mediaType(anyOf(schemaReference(FIELD_ERRORS), schemaReference(ERROR_DTO),
                        schemaReference(STANDARD_ERROR)))
                        .addExamples("Invalid fields", example(MISSING_EMAIL))
                        .addExamples("Rejected CAPTCHA", example(REJECTED_CAPTCHA))
                        .addExamples("Malformed JSON", example(STANDARD_BAD_REQUEST))));

        addNotFoundResponse(components, USER_NOT_FOUND, MISSING_USER);
        addNotFoundResponse(components, ORDER_NOT_FOUND, MISSING_ORDER);
        addNotFoundResponse(components, GUEST_ORDER_NOT_FOUND, MISSING_GUEST_ORDER);
        addNotFoundResponse(components, OFFER_NOT_FOUND, MISSING_OFFER);
        addNotFoundResponse(components, APPOINTMENT_NOT_FOUND, MISSING_APPOINTMENT);
        addNotFoundResponse(components, PAYMENT_NOT_FOUND, MISSING_PAYMENT);
        addNotFoundResponse(components, RESOURCE_NOT_FOUND, MISSING_RESOURCE);
        addResponse(components, EMAIL_ALREADY_USED, "The email address belongs to another account",
                jsonContent(mediaType(schemaReference(ERROR_DTO))
                        .addExamples("Email already used", example(EMAIL_ALREADY_REGISTERED))));

        addResponse(components, CHECKOUT_FAILURE, "Stripe Checkout could not be created. The booking may already be "
                + "saved. Retry it with the same Idempotency-Key", jsonContent(serverError()));
        addResponse(components, UNEXPECTED_FAILURE, "The server or an external service failed",
                jsonContent(serverError()));
    }

    private static void addNotFoundResponse(Components components, String responseReference, String exampleBody) {
        addResponse(components, responseReference, "The requested or referenced resource does not exist",
                jsonContent(mediaType(schemaReference(ERROR_DTO)).addExamples("Not found", example(exampleBody))));
    }

    private static void addResponse(Components components, String responseReference, String description,
                                    Content content) {
        components.addResponses(responseReference.substring(RESPONSES_PREFIX.length()),
                new ApiResponse().description(description).content(content));
    }

    private static Content jsonContent(MediaType mediaType) {
        return new Content().addMediaType(APPLICATION_JSON_VALUE, mediaType);
    }

    private static MediaType rejectedToken() {
        return mediaType(schemaReference(STANDARD_ERROR))
                .addExamples("Rejected token", example(STANDARD_UNAUTHORIZED));
    }

    private static MediaType serverError() {
        return mediaType(schemaReference(STANDARD_ERROR))
                .addExamples("Server error", example(STANDARD_SERVER_ERROR));
    }

    private static MediaType mediaType(Schema<?> schema) {
        return new MediaType().schema(schema);
    }

    /** Parses the body so that the document contains a JSON value instead of a string. */
    private static Example example(String body) {
        try {
            return new Example().value(Json.mapper().readTree(body));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid example in the API description", exception);
        }
    }

    private static Schema<?> schemaReference(String schemaName) {
        return new Schema<>().$ref(Components.COMPONENTS_SCHEMAS_REF + schemaName);
    }

    private static Schema<?> anyOf(Schema<?>... alternatives) {
        Schema<?> schema = new Schema<>();
        for (Schema<?> alternative : alternatives) {
            schema.addAnyOfItem(alternative);
        }
        return schema;
    }
}
