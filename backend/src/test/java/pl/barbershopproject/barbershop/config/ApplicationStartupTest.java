package pl.barbershopproject.barbershop.config;

import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.scheduling.TaskScheduler;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Boot startup with no component scanning, database, network clients or shared Testcontainers. */
class ApplicationStartupTest {

    @ParameterizedTest
    @CsvSource({"'', No active profile", "default, Unknown profile", "staging, Unknown profile",
            "'dev,prod', Conflicting profiles", "'prod,dev', Conflicting profiles",
            "'prod,test', Conflicting profiles", "'integration-test,prod', Conflicting profiles",
            "'dev,integration-test', Conflicting profiles", "'test,integration-test', Conflicting profiles",
            "'dev,other', Conflicting profiles", "test, Test profiles", "integration-test, Test profiles"})
    void rejectsInvalidRuntimeProfilesBeforeInfrastructure(String profiles, String expected) {
        assertRejected(Map.of(), expected, "--spring.profiles.active=" + profiles, "--spring.profiles.default=dev");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void commandLineOverridesEnvironmentBeforeValidation(String profile) {
        String key = (profile.equals("dev") ? "sk_live_" : "rk_test_") + UUID.randomUUID();
        String expected = profile.equals("dev") ? "Live Stripe" : "STRIPE_ALLOW_TEST_KEYS";
        assertRejected(Map.of("SPRING_PROFILES_ACTIVE", "test", "STRIPE_SECRET_KEY", "sk_test_" + UUID.randomUUID()),
                expected, "--spring.profiles.active=" + profile, "--stripe.secret-key=" + key);
    }

    @ParameterizedTest
    @MethodSource("pl.barbershopproject.barbershop.config.StartupConfigurationInitializerTest#invalidLifetimes")
    void rejectsInvalidCommandLineLifetimeBeforeInfrastructure(String variable, String property, String value) {
        Map<String, Object> variables = StartupConfigurationInitializerTest.runtimeVariables();
        variables.put(variable, "5");
        assertRejected(variables, property, "--spring.profiles.active=dev", "--" + property + "=" + value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "", "  "})
    void rejectsInvalidCommandLineSameSiteBeforeInfrastructure(String value) {
        String property = "application.security.refresh-cookie-same-site";
        assertRejected(StartupConfigurationInitializerTest.runtimeVariables(), property,
                "--spring.profiles.active=dev", "--" + property + "=" + value);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rejectedDurationAndCredentialsStayOutOfStartupLogs(CapturedOutput output) {
        Map<String, Object> variables = StartupConfigurationInitializerTest.runtimeVariables();
        String marker = UUID.randomUUID().toString();
        variables.put("PAYMENT_LINK_VALIDITY_HOURS", marker);
        assertRejected(variables, "payment.link-validity-hours", "--spring.profiles.active=dev");
        assertThat(output.getAll()).contains("payment.link-validity-hours")
                .doesNotContain(marker, variables.get("JWT_SECRET_KEY").toString(),
                        variables.get("PAYMENT_LINK_SECRET").toString());
    }

    @ParameterizedTest
    @CsvSource({"spring.flyway.locations=classpath:db/dev-migration, spring.flyway.locations",
            "application.security.refresh-cookie-secure=false, refresh-cookie-secure",
            "spring.jpa.show-sql=true, spring.jpa.show-sql",
            "springdoc.api-docs.enabled=true, springdoc.api-docs.enabled",
            "server.forward-headers-strategy=framework, server.forward-headers-strategy",
            "server.forward-headers-strategy=native, server.tomcat.remoteip.internal-proxies"})
    void rejectsUnsafeCommandLineOverridesEvenWhenTheEnvironmentIsSafe(String setting, String expected) {
        assertRejected(Map.of("SPRING_PROFILES_ACTIVE", "prod", "STRIPE_ALLOW_TEST_KEYS", "true",
                "STRIPE_SECRET_KEY", "sk_test_" + UUID.randomUUID()), expected, "--" + setting);
    }

    private static void assertRejected(Map<String, Object> variables, String expected, String... args) {
        StandardEnvironment environment = new StandardEnvironment();
        MutablePropertySources sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        sources.replace(name, new SystemEnvironmentPropertySource(name, variables));

        SpringApplication app = new SpringApplication(InfrastructureProbe.class);
        app.setEnvironment(environment);
        app.setBannerMode(Banner.Mode.OFF);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setRegisterShutdownHook(false);
        app.setDefaultProperties(Map.of("spring.config.location", "file:./src/main/resources/"));
        // Simulate the executable classpath while keeping Boot's built-in initializers.
        app.setInitializers(app.getInitializers().stream()
                .filter(initializer -> !(initializer instanceof TestStartupConfigurationInitializer)).toList());
        app.addInitializers(new StartupConfigurationInitializer());

        List<String> stages = new ArrayList<>();
        app.addListeners(event -> {
            if (event instanceof ApplicationContextInitializedEvent || event instanceof ApplicationPreparedEvent) {
                stages.add(event.getClass().getSimpleName());
            }
        });
        assertThatThrownBy(() -> app.run(args)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expected).hasNoCause();
        assertThat(stages).isEmpty();
    }

    /** Reaching any one of these bean factories would violate the startup boundary. */
    static class InfrastructureProbe {
        @Bean
        DataSource dataSource() {
            throw new AssertionError("DataSource initialized before validation");
        }

        @Bean
        Flyway flyway() {
            throw new AssertionError("Flyway initialized before validation");
        }

        @Bean
        EntityManagerFactory entityManagerFactory() {
            throw new AssertionError("JPA initialized before validation");
        }

        @Bean
        TaskScheduler taskScheduler() {
            throw new AssertionError("Scheduler initialized before validation");
        }
    }
}
