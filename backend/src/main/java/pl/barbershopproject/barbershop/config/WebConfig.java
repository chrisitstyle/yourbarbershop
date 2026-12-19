package pl.barbershopproject.barbershop.config;

import org.jspecify.annotations.NonNull;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class WebConfig {

    @Bean
    TrustedFrontend trustedFrontend(Environment environment) {
        return EnvironmentProfile.DEV.isSoleProfile(environment)
                ? TrustedFrontend.LOCAL : TrustedFrontend.PRODUCTION;
    }

    @Bean
    public WebMvcConfigurer corsConfigurer(TrustedFrontend frontend) {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(@NonNull CorsRegistry registry) {
                registry.addMapping("/**")
                        .allowedOrigins(frontend.origin())
                        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                        .allowedHeaders("*")
                        .allowCredentials(true)
                        .maxAge(3600);
            }
        };
    }

}
