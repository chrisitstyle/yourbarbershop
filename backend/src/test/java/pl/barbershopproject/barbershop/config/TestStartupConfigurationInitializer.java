package pl.barbershopproject.barbershop.config;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Registered only on the test classpath. Never allow a test context to use a runtime profile. */
public final class TestStartupConfigurationInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        var profile = EnvironmentProfile.require(environment);
        if (!profile.isTest()) {
            throw new IllegalStateException("Tests require the test or integration-test profile.");
        }
        StripeConfigurationValidator.validate(Binder.get(environment), profile);
    }
}
