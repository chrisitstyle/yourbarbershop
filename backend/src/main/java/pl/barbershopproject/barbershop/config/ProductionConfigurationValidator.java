package pl.barbershopproject.barbershop.config;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Enforces production invariants on effective settings, including environment and command-line overrides. */
final class ProductionConfigurationValidator {

    private ProductionConfigurationValidator() {
    }

    /**
     * Checks production cookies, API documentation, SQL output, schema management and
     * Stripe, payment and OAuth2 destinations before context refresh.
     *
     * @param environment source of the deployment's frontend and backend base URLs
     * @param binder resolves effective settings including command-line overrides
     * @throws IllegalStateException if a production safeguard is violated
     */
    static void validate(Environment environment, Binder binder) {
        requireSetting(binder, "application.security.refresh-cookie-secure", "true");
        requireSetting(binder, "application.security.refresh-cookie-same-site", "None");
        requireSetting(binder, "springdoc.api-docs.enabled", "false");
        requireSetting(binder, "springdoc.swagger-ui.enabled", "false");
        validateJpa(binder);
        requireSetting(binder, "spring.flyway.enabled", "true");
        String[] locations = binder.bind("spring.flyway.locations", String[].class).orElse(new String[0]);
        if (!Arrays.equals(locations, new String[]{"classpath:db/migration"})) {
            throw new IllegalStateException("Set spring.flyway.locations to classpath:db/migration only in prod.");
        }
        requireSetting(binder, "stripe.api-base-url", "https://api.stripe.com", "https://api.stripe.com/");
        validatePaymentUrls(environment, binder);
        validateCallbacks(environment, binder);
    }

    /** Native JPA properties can override the Boot defaults before Hibernate starts. */
    private static void validateJpa(Binder binder) {
        requireSetting(binder, "spring.jpa.show-sql", "false");
        requireSetting(binder, "spring.jpa.hibernate.ddl-auto", "validate", "none");
        var properties = binder.bind("spring.jpa.properties", Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        if (Boolean.parseBoolean(properties.get("hibernate.show_sql"))) {
            throw new IllegalStateException("Disable spring.jpa.properties.hibernate.show_sql in prod.");
        }
        for (String action : List.of("hibernate.hbm2ddl.auto", "jakarta.persistence.schema-generation.database.action",
                "javax.persistence.schema-generation.database.action")) {
            String value = properties.get(action);
            if (value != null && !"none".equalsIgnoreCase(value) && !"validate".equalsIgnoreCase(value)) {
                throw new IllegalStateException("Remove the schema generation override spring.jpa.properties." + action + " in prod.");
            }
        }
    }

    private static void validatePaymentUrls(Environment environment, Binder binder) {
        if (environment.containsProperty("FRONTEND_URL")) {
            PublicUrlValidator.requireBase("FRONTEND_URL", baseUrl(environment, "FRONTEND_URL"));
        }
        PublicUrlValidator.requireHttps("STRIPE_SUCCESS_URL", value(binder, "stripe.success-url"));
        PublicUrlValidator.requireHttps("STRIPE_CANCEL_URL", value(binder, "stripe.cancel-url"));
        PublicUrlValidator.requireBase("PAYMENT_LINK_URL", value(binder, "payment.link-url"));
    }

    private static void validateCallbacks(Environment environment, Binder binder) {
        String backend = baseUrl(environment, "PUBLIC_BACKEND_URL");
        PublicUrlValidator.requireBase("PUBLIC_BACKEND_URL", backend);
        for (String provider : List.of("google", "github")) {
            String name = "spring.security.oauth2.client.registration." + provider + ".redirect-uri";
            if (!value(binder, name).equals(backend + "/login/oauth2/code/" + provider)) {
                throw new IllegalStateException("Restore " + name + " to the callback derived from PUBLIC_BACKEND_URL.");
            }
        }
    }

    private static String baseUrl(Environment environment, String name) {
        try {
            return environment.getProperty(name, "");
        } catch (IllegalArgumentException _) {
            throw new IllegalStateException("Set " + name + " to a valid HTTPS base URL.");
        }
    }

    private static void requireSetting(Binder binder, String name, String... allowed) {
        String actual = value(binder, name);
        if (Arrays.stream(allowed).noneMatch(actual::equalsIgnoreCase)) {
            throw new IllegalStateException("In prod set " + name + " to " + String.join(" or ", allowed) + ".");
        }
    }

    private static String value(Binder binder, String name) {
        return binder.bind(name, String.class).orElse("");
    }
}
