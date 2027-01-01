package pl.barbershopproject.barbershop.config.openapi;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Documents the map returned for an invalid request body.
 *
 * <p>Used only to generate the API description. The actual response is a plain map.</p>
 */
@Schema(type = "object", additionalPropertiesSchema = String.class,
        description = "Validation messages keyed by field name, or by object name for rules covering several fields",
        example = "{\"email\":\"Email jest wymagany\"}")
public interface FieldErrors {
}
