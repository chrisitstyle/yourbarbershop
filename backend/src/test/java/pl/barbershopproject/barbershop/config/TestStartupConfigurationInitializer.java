package pl.barbershopproject.barbershop.config;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

/** Registered only on the test classpath. Never allow a test context to use a runtime profile. */
public final class TestStartupConfigurationInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        EnvironmentProfile profile = EnvironmentProfile.require(environment);
        if (!profile.isTest()) {
            throw new IllegalStateException("Tests require the test or integration-test profile.");
        }
        Binder binder = Binder.get(environment);
        StripeConfigurationValidator.validate(binder, profile);
        ForwardedHeadersConfigurationValidator.validateForwardedHeadersConfiguration(binder, profile);
    }
}
