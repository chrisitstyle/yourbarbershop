package pl.barbershopproject.barbershop.config.openapi;

import io.swagger.v3.oas.annotations.responses.ApiResponse;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Describes the only authentication error of a public operation: a rejected optional bearer token.
 *
 * <p>This annotation is documentation only. It does not make an operation public.</p>
 */
@ApiResponse(responseCode = "401", ref = OpenApiErrorResponses.INVALID_BEARER_TOKEN)
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PublicAccessDocumentation {
}
