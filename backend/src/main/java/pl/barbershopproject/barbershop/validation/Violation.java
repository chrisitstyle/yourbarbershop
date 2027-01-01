package pl.barbershopproject.barbershop.validation;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Describes one invalid request value.
 *
 * @param fieldName name of the header or parameter, or the server-side name of the whole request body
 * @param errorMessage validation message
 */
@Schema(description = "One invalid request value")
public record Violation(
        @Schema(description = "Header or parameter name. For body fields, this is the server-side name of the whole "
                + "body, not the field", requiredMode = Schema.RequiredMode.REQUIRED, example = "Idempotency-Key")
        String fieldName,
        @Schema(description = "Validation message", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "Idempotency-Key nie może być pusty")
        String errorMessage
) {
}
