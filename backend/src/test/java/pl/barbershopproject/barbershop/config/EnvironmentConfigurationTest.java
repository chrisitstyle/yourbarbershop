package pl.barbershopproject.barbershop.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenConfiguration;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenProperties;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loads each resource tree in isolation, without starting external clients or a database. */
class EnvironmentConfigurationTest {

    private ApplicationContextRunner config(String resources, Map<String, Object> variables) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                    String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
                    sources.replace(name, new SystemEnvironmentPropertySource(name, variables));
                })
                .withPropertyValues("spring.config.location=file:./src/" + resources + "/resources/")
                .withInitializer(new ConfigDataApplicationContextInitializer());
    }

    @ParameterizedTest
    @CsvSource({
            "main, dev,              true,  true,  true,  true",
            "main, prod,             false, true,  true,  false",
            "test, test,             false, false, false, false",
            "test, integration-test, true,  false, false, false"
    })
    void profilesSelectDiagnosticsMigrationsAndSchedulers(String resources, String profile,
            boolean diagnostics, boolean baseline, boolean checkout, boolean refunds) {
        config(resources, Map.of()).withPropertyValues("spring.profiles.active=" + profile).run(context -> {
            assertThat(context).hasNotFailed();
            var env = context.getEnvironment();
            assertThat(env.getActiveProfiles()).containsExactly(profile);
            assertThat(env.getProperty("spring.jpa.show-sql", Boolean.class)).isEqualTo(diagnostics);
            assertThat(env.getProperty("springdoc.api-docs.enabled", Boolean.class)).isEqualTo(diagnostics);
            assertThat(env.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isEqualTo(diagnostics);
            assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isTrue();
            assertThat(env.getProperty("spring.flyway.baseline-on-migrate", Boolean.class)).isEqualTo(baseline);
            assertThat(env.getProperty("spring.flyway.locations")).isEqualTo(profile.equals("dev")
                    ? "classpath:db/migration,classpath:db/dev-migration" : "classpath:db/migration");
            assertThat(env.getProperty("application.checkout.enabled", Boolean.class)).isEqualTo(checkout);
            assertThat(env.getProperty("application.refunds.reconciliation.enabled", Boolean.class)).isEqualTo(refunds);
        });
    }

    @ParameterizedTest
    @CsvSource({"dev, 127.0.0.1", "prod, localhost"})
    void onlyDevDefaultsToIpv4Loopback(String profile, String host) {
        config("main", Map.of("MYSQL_DATABASE", "local_test"))
                .withPropertyValues("spring.profiles.active=" + profile).run(context -> {
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("spring.datasource.url")).isEqualTo(
                            "jdbc:mysql://" + host + ":3306/local_test?sessionVariables=sql_mode='NO_ENGINE_SUBSTITUTION'"
                                    + "&jdbcCompliantTruncation=false");
                    assertThat(env.getProperty("spring.data.redis.host")).isEqualTo(host);
                    assertThat(env.getProperty("spring.data.redis.port")).isEqualTo("6379");
                });
    }

    @Test
    void devHonorsExplicitDatabaseAndValkeyAddresses() {
        String jdbcUrl = "jdbc:mysql://database:3306/override";
        config("main", Map.of("SPRING_DATASOURCE_URL", jdbcUrl, "VALKEY_HOST", "valkey", "VALKEY_PORT", "6380"))
                .withPropertyValues("spring.profiles.active=dev").run(context -> {
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("spring.datasource.url")).isEqualTo(jdbcUrl);
                    assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("valkey");
                    assertThat(env.getProperty("spring.data.redis.port")).isEqualTo("6380");
                });
    }

    @Test
    void testResourcesSelectTestWithoutImportingRuntimeDefaults() {
        config("test", Map.of()).run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getActiveProfiles()).containsExactly("test");
            assertThat(env.containsProperty("spring.datasource.url")).isFalse();
            assertThat(env.containsProperty("stripe.api-base-url")).isFalse();
            assertThat(env.getProperty("spring.mail.host")).isEqualTo("localhost");
            assertThat(env.getProperty("spring.sql.init.mode")).isEqualTo("never");
        });
    }

    @Test
    void runtimeDoesNotSelectAProfileOrSupplyLocalPaymentUrls() {
        config("main", Map.of()).run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getActiveProfiles()).isEmpty();
            assertThat(env.containsProperty("FRONTEND_URL")).isFalse();
        });
    }

    @Test
    void devProvidesLocalPaymentUrlsAndAcceptsRefreshAndSchedulerOverrides() {
        config("main", Map.of("REFRESH_TOKEN_DAYS", "7", "REFRESH_COOKIE_SECURE", "true",
                "REFRESH_COOKIE_SAME_SITE", "None", "CHECKOUT_RECONCILIATION_ENABLED", "false",
                "REFUND_RECONCILIATION_ENABLED", "false"))
                .withPropertyValues("spring.profiles.active=dev")
                .withUserConfiguration(RefreshTokenConfiguration.class).run(context -> {
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("stripe.success-url")).isEqualTo("http://localhost:3000/payment/success");
                    assertThat(env.getProperty("stripe.cancel-url")).isEqualTo("http://localhost:3000/payment/cancel");
                    assertThat(env.getProperty("payment.link-url")).isEqualTo("http://localhost:3000/payment");
                    assertThat(env.getProperty("application.checkout.enabled", Boolean.class)).isFalse();
                    assertThat(env.getProperty("application.refunds.reconciliation.enabled", Boolean.class)).isFalse();
                    var refresh = context.getBean(RefreshTokenProperties.class);
                    assertThat(refresh.tokenLifetime()).isEqualTo(Duration.ofDays(7));
                    assertThat(refresh.secureCookie()).isTrue();
                    assertThat(refresh.cookieSameSite()).isEqualTo("None");
                });
    }

    @Test
    void productionUsesSeparateBackendCallbacksAndExplicitPaymentUrlsWithoutFrontendBase() {
        config("main", Map.of("PUBLIC_BACKEND_URL", "https://api.example",
                "STRIPE_SUCCESS_URL", "https://shop.example/success",
                "STRIPE_CANCEL_URL", "https://shop.example/cancel",
                "PAYMENT_LINK_URL", "https://pay.example/retry"))
                .withPropertyValues("spring.profiles.active=prod").run(context -> {
                    var env = context.getEnvironment();
                    for (String provider : new String[]{"google", "github"}) {
                        assertThat(env.getProperty("spring.security.oauth2.client.registration." + provider + ".redirect-uri"))
                                .isEqualTo("https://api.example/login/oauth2/code/" + provider);
                    }
                    assertThat(env.getProperty("stripe.success-url")).isEqualTo("https://shop.example/success");
                    assertThat(env.getProperty("stripe.cancel-url")).isEqualTo("https://shop.example/cancel");
                    assertThat(env.getProperty("payment.link-url")).isEqualTo("https://pay.example/retry");
                });
    }

    @Test
    void productionHasNoLocalFallbackForMissingPaymentUrls() {
        config("main", Map.of("STRIPE_SUCCESS_URL", "https://shop.example/success"))
                .withPropertyValues("spring.profiles.active=prod").run(context -> {
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("stripe.success-url")).isEqualTo("https://shop.example/success");
                    assertThatThrownBy(() -> env.getProperty("stripe.cancel-url"))
                            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("FRONTEND_URL");
                    assertThatThrownBy(() -> env.getProperty("payment.link-url"))
                            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("FRONTEND_URL");
                });
    }
}
