package pl.barbershopproject.barbershop.config.openapi;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Documents the Spring Boot body of errors that no exception handler maps.
 *
 * <p>Used only to generate the API description. Spring Boot creates the actual response.</p>
 *
 * @param timestamp time of the error
 * @param status HTTP status code
 * @param error HTTP reason phrase
 */
@Schema(description = "Standard error body without details of the cause")
public record StandardError(
        @Schema(description = "Time of the error in UTC", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "2027-08-17T12:30:00.125Z")
        Instant timestamp,
        @Schema(description = "HTTP status code", requiredMode = Schema.RequiredMode.REQUIRED, example = "400")
        int status,
        @Schema(description = "HTTP reason phrase", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "Bad Request")
        String error
) {
}
