package pl.barbershopproject.barbershop.config.openapi;

import io.swagger.v3.oas.annotations.responses.ApiResponse;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Describes the responses for a missing or rejected bearer token and for a missing administrator role.
 *
 * <p>This annotation is documentation only. The security filter chain enforces access.</p>
 */
@ApiResponse(responseCode = "401", ref = OpenApiErrorResponses.AUTHENTICATION_REQUIRED)
@ApiResponse(responseCode = "403", ref = OpenApiErrorResponses.ADMINISTRATOR_REQUIRED)
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AdministratorAccessDocumentation {
}
