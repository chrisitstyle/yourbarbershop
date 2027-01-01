package pl.barbershopproject.barbershop.auth;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpHeaders;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Adds the browser source check to the OpenAPI description of operations that issue, rotate or clear
 * the refresh cookie.
 *
 * <p>This annotation is documentation only and has no effect on request handling. The check is enforced by
 * {@link pl.barbershopproject.barbershop.config.TrustedOriginFilter}, which selects the protected paths
 * itself. Adding this annotation to an operation does not protect it, and removing it does not disable
 * the check.</p>
 */
@Parameter(name = HttpHeaders.ORIGIN, in = ParameterIn.HEADER, schema = @Schema(type = "string"),
        description = "Exact origin of the trusted frontend, sent automatically by browsers. "
                + "May be omitted only when a trusted Referer is sent")
@Parameter(name = HttpHeaders.REFERER, in = ParameterIn.HEADER, schema = @Schema(type = "string"),
        description = "URL within the trusted frontend origin. Checked only when Origin is absent")
@ApiResponse(responseCode = "403", description = "Missing, repeated or untrusted Origin or Referer. The body is empty, "
        + "or the text `Invalid CORS request` without a Content-Type if the Origin is untrusted",
        content = @Content)
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface TrustedOriginDocumentation {
}
