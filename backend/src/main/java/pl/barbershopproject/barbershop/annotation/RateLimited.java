package pl.barbershopproject.barbershop.annotation;

import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.REQUEST_LIMIT_EXCEEDED;

/**
 * Custom annotation used to apply rate limiting to specific controller methods.
 * It defines the maximum number of requests a single IP address can make
 * within a specified time window.
 *
 * <p>Also documents the HTTP 429 response written by the interceptor for the annotated operation.</p>
 */
@ApiResponse(responseCode = "429", description = "Request limit for this client IP address and endpoint exceeded",
        headers = @Header(name = HttpHeaders.RETRY_AFTER, required = true,
                description = "Seconds until the current limit window ends",
                schema = @Schema(type = "integer", format = "int64", minimum = "0")),
        content = @Content(mediaType = MediaType.TEXT_PLAIN_VALUE, schema = @Schema(type = "string",
                description = "Message in Polish with the waiting time rounded up to minutes"),
                examples = @ExampleObject(name = "Limit exceeded", value = REQUEST_LIMIT_EXCEEDED)))
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimited {

    /**
     * Maximum number of allowed requests.
     *
     * @return the request limit
     */
    int limit() default 5;

    /**
     * Time window in seconds during which the limit applies
     * (e.g., 5 requests per 60 seconds).
     *
     * @return the time window in seconds
     */
    int timeWindowSeconds() default 60;
}
