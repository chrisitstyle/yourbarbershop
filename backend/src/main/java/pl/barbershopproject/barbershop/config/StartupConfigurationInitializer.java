package pl.barbershopproject.barbershop.config;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenProperties;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkProperties;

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
     * Checks the active profile, credentials, trusted proxies, token and payment settings and production
     * safeguards before any infrastructure beans can be created.
     *
     * @param context unrefreshed context with Config Data and launch overrides applied
     * @throws IllegalStateException if the environment or settings cannot safely be used
     * @throws IllegalArgumentException if the JWT signing key is invalid
     */
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        EnvironmentProfile profile = EnvironmentProfile.require(environment);
        if (profile.isTest()) {
            throw new IllegalStateException("Test profiles are not allowed in the application. Activate dev or prod.");
        }
        Binder binder = Binder.get(environment);
        try {
            StripeConfigurationValidator.validate(binder, profile);
            ForwardedHeadersConfigurationValidator.validateForwardedHeadersConfiguration(binder, profile);
            if (profile == EnvironmentProfile.PROD) {
                ProductionConfigurationValidator.validate(environment, binder);
            }
            for (String property : REQUIRED_CREDENTIALS) {
                requireValue(binder, property);
            }
            JwtService.decodeSigningKey(requireValue(binder, "application.security.jwt.signing-secret"));
            validateTokenAndPaymentSettings(binder);
        } catch (BindException ex) {
            // Boot's binding diagnostics can include rejected values and nested conversion errors.
            throw new IllegalStateException("Invalid startup setting. Check the value of " + ex.getName() + ".");
        }
    }

    /**
     * A standalone Binder does not apply the validation normally triggered by @Validated
     * during bean creation. Keep the validator local to startup and report only safe hints.
     */
    private static void validateTokenAndPaymentSettings(Binder binder) {
        // Empty durations would silently fall back to the records' @DefaultValue.
        for (String name : List.of("application.security.refresh-token-days", "payment.link-validity-hours")) {
            if (binder.bind(name, String.class).map(String::isBlank).orElse(false)) {
                throw new IllegalStateException("Set " + name + " to a positive duration or omit it for the default.");
            }
        }
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            RefreshTokenProperties refresh = binder.bindOrCreate("application.security", RefreshTokenProperties.class);
            if (!validator.validate(refresh).isEmpty()) {
                throw new IllegalStateException("Set application.security.refresh-token-days to a positive duration "
                        + "and application.security.refresh-cookie-same-site to Strict, Lax or None.");
            }
            JwtProperties jwt = binder.bindOrCreate("application.security.jwt", JwtProperties.class);
            if (!validator.validate(jwt).isEmpty()) {
                throw new IllegalStateException("Set application.security.jwt.token-lifetime and "
                        + "application.security.jwt.access-token-lifetime to positive durations.");
            }
            PaymentLinkProperties payment = binder.bindOrCreate("payment", PaymentLinkProperties.class);
            if (!validator.validate(payment).isEmpty()) {
                throw new IllegalStateException("Set payment.link-validity-hours to a positive duration "
                        + "and payment.link-url to a non-blank URL.");
            }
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
