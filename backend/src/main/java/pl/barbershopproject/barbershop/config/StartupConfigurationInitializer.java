package pl.barbershopproject.barbershop.config;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenProperties;

import java.util.List;

/**
 * Checks the effective runtime configuration after Config Data and before context refresh.
 * No beans are requested here: a rejected launch must not connect to MySQL or run Flyway.
 */
public final class StartupConfigurationInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final List<String> REQUIRED_CREDENTIALS = List.of(
            "spring.datasource.username", "spring.datasource.password",
            "spring.mail.username", "spring.mail.password",
            "spring.security.oauth2.client.registration.google.client-id",
            "spring.security.oauth2.client.registration.google.client-secret",
            "spring.security.oauth2.client.registration.github.client-id",
            "spring.security.oauth2.client.registration.github.client-secret",
            "google.recaptcha.secret", "stripe.webhook-secret", "payment.link-secret");

    /**
     * @throws IllegalStateException if the environment or settings cannot safely be used
     * @throws IllegalArgumentException if the JWT signing key is invalid
     */
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        EnvironmentProfile profile = EnvironmentProfile.require(environment);
        if (profile.isTest()) {
            throw new IllegalStateException("Test profiles are not allowed in the application. Activate dev or prod.");
        }
        var binder = Binder.get(environment);
        try {
            StripeConfigurationValidator.validate(binder, profile);
            if (profile == EnvironmentProfile.PROD) {
                ProductionConfigurationValidator.validate(environment, binder);
            }
            // Apply the cookie record's Secure / SameSite invariant before Flyway, even in dev.
            binder.bind("application.security", RefreshTokenProperties.class);
            for (String property : REQUIRED_CREDENTIALS) {
                requireValue(binder, property);
            }
            JwtService.decodeSigningKey(requireValue(binder, "application.security.jwt.signing-secret"));
        } catch (BindException ex) {
            // Boot's binding diagnostics can include rejected values and nested conversion errors.
            throw new IllegalStateException("Invalid startup setting. Check the value of " + ex.getName() + ".");
        }
    }

    private static String requireValue(Binder binder, String name) {
        String value = binder.bind(name, String.class).orElse("");
        if (value.isBlank() || value.contains("${")) {
            throw new IllegalStateException("Missing credential. Configure " + name + " before starting the application.");
        }
        return value;
    }
}
