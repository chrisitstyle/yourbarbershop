package pl.barbershopproject.barbershop.config;

import org.jspecify.annotations.NonNull;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;

@Configuration
class WebConfig {

    @Bean
    TrustedFrontend trustedFrontend(Environment environment) {
        return EnvironmentProfile.DEV.isSoleProfile(environment)
                ? TrustedFrontend.LOCAL : TrustedFrontend.PRODUCTION;
    }

    /**
     * Defines the only CORS policy. Spring Security applies it too, so it also covers responses sent before a
     * controller is reached, such as HTTP 401 and 403.
     *
     * <p>Exposed headers can be read by JavaScript of the trusted frontend. Listing a header here does not add it to
     * any response.</p>
     */
    @Bean
    public WebMvcConfigurer corsConfigurer(TrustedFrontend frontend) {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(@NonNull CorsRegistry registry) {
                registry.addMapping("/**")
                        .allowedOrigins(frontend.origin())
                        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                        .allowedHeaders("*")
                        .exposedHeaders(ApplicationHttpHeaders.TOTAL_COUNT, HttpHeaders.RETRY_AFTER)
                        .allowCredentials(true)
                        .maxAge(3600);
            }
        };
    }

}
