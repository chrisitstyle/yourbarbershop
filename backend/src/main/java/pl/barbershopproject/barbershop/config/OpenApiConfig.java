package pl.barbershopproject.barbershop.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pl.barbershopproject.barbershop.auth.refresh.RefreshCookieService;
import pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses;

/** Defines API metadata, security schemes and the headers and error responses shared by several operations. */
@Configuration
public class OpenApiConfig {

    public static final String REFRESH_COOKIE_SECURITY = "refreshCookie";
    public static final String NO_STORE_HEADER = "#/components/headers/NoStore";
    public static final String REFRESH_COOKIE_HEADER = "#/components/headers/RefreshCookie";

    private static final String BEARER_SECURITY = "bearerAuth";

    /** @return API description that requires a bearer token unless an operation declares otherwise */
    @Bean
    public OpenAPI customOpenAPI() {
        Components components = new Components()
                .addSecuritySchemes(BEARER_SECURITY, bearerScheme())
                .addSecuritySchemes(REFRESH_COOKIE_SECURITY, refreshCookieScheme())
                .addHeaders("NoStore", noStoreHeader())
                .addHeaders("RefreshCookie", refreshCookieHeader());
        OpenApiErrorResponses.registerErrorResponses(components);

        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SECURITY))
                .components(components)
                .info(new Info()
                        .title("YourBarbershop API")
                        .version("1.0")
                        .description("""
                                API documentation for the Barbershop reservation system.

                                Public operations need no credentials. However, a bearer token sent to any operation \
                                is always checked: an invalid or expired token returns 401 even when the operation \
                                is public. Omit the Authorization header to call a public operation anonymously.

                                Error responses have several formats, described for each operation. In addition, any \
                                operation can return:
                                - 405, 415 or 500 with a `StandardError` body.
                                - 406 if the Accept header allows no supported format of a successful response.
                                - 403 with the text `Invalid CORS request` and no Content-Type if a browser request \
                                comes from an untrusted origin.

                                `ErrorDTO` is always returned as `application/json`, even if the Accept header does not \
                                allow it. `StandardError` and validation messages need an Accept header that allows \
                                JSON. Otherwise they keep their status, but the body is an HTML page for `text/html` \
                                or empty for other formats.""")
                        .contact(new Contact()
                                .name("Chris (@chrisitstyle)")
                                .url("https://github.com/chrisitstyle")));
    }

    private static SecurityScheme bearerScheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description("Access token returned by login, registration or refresh");
    }

    private static SecurityScheme refreshCookieScheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.COOKIE)
                .name(RefreshCookieService.REFRESH_COOKIE_NAME)
                .description("Opaque HttpOnly refresh token, sent by browsers only to /auth paths. "
                        + "It does not grant access to other operations");
    }

    private static Header noStoreHeader() {
        return new Header()
                .description("The response must not be cached")
                .required(true)
                .schema(new StringSchema().example("no-store"));
    }

    private static Header refreshCookieHeader() {
        return new Header()
                .description("New refresh_token cookie with HttpOnly, Path=/auth and a limited Max-Age. "
                        + "Secure and SameSite depend on the deployment")
                .required(true)
                .schema(new StringSchema());
    }
}
