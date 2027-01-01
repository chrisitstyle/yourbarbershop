package pl.barbershopproject.barbershop.config;

import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenConfiguration;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenProperties;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkConfiguration;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkProperties;

import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises effective runtime Config Data without starting the application or importing a local .env. */
class StartupConfigurationInitializerTest {

    private static ApplicationContextRunner config(String profile, Map<String, Object> overrides) {
        Map<String, Object> variables = new HashMap<>(overrides);
        variables.putIfAbsent("FRONTEND_URL", "https://shop.example");
        return runtime(profile, variables);
    }

    private static ApplicationContextRunner runtime(String profile, Map<String, Object> overrides) {
        Map<String, Object> variables = runtimeVariables();
        variables.putAll(overrides);
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                    String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
                    sources.replace(name, new SystemEnvironmentPropertySource(name, variables));
                })
                .withPropertyValues("spring.config.location=file:./src/main/resources/", "spring.profiles.active=" + profile)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withInitializer(new StartupConfigurationInitializer());
    }

    static Map<String, Object> runtimeVariables() {
        Map<String, Object> variables = new HashMap<>();
        for (String name : new String[]{"MYSQL_USERNAME", "MYSQL_PASSWORD", "GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET",
                "GITHUB_CLIENT_ID", "GITHUB_CLIENT_SECRET", "GOOGLE_RECAPTCHA_SECRET", "MAIL_USERNAME",
                "MAIL_PASSWORD", "STRIPE_WEBHOOK_SECRET", "PAYMENT_LINK_SECRET"}) {
            variables.put(name, UUID.randomUUID().toString());
        }
        variables.put("JWT_SECRET_KEY", Base64.getEncoder().encodeToString(new byte[32]));
        variables.put("STRIPE_SECRET_KEY", "sk_test_" + UUID.randomUUID());
        variables.put("STRIPE_ALLOW_TEST_KEYS", "true");
        variables.put("PUBLIC_BACKEND_URL", "https://api.example");
        return variables;
    }

    static Stream<Arguments> invalidLifetimes() {
        return Map.of("REFRESH_TOKEN_DAYS", "application.security.refresh-token-days",
                        "JWT_ACCESS_EXPIRATION_MINUTES", "application.security.jwt.access-token-lifetime",
                        "JWT_EXPIRATION_HOURS", "application.security.jwt.token-lifetime",
                        "PAYMENT_LINK_VALIDITY_HOURS", "payment.link-validity-hours")
                .entrySet().stream().flatMap(setting -> Stream.of("0", "-1", "invalid", "", "  ")
                        .map(value -> Arguments.of(setting.getKey(), setting.getValue(), value)));
    }

    @ParameterizedTest
    @MethodSource("invalidLifetimes")
    void rejectsLifetimeFromEnvironmentBeforeRefresh(String variable, String property, String value) {
        config("dev", Map.of(variable, value)).run(context -> assertThat(context.getStartupFailure())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(property).hasNoCause());
    }

    @ParameterizedTest
    @MethodSource("invalidLifetimes")
    void rejectsDirectLifetimeOverrideBeforeRefresh(String variable, String property, String value) {
        config("prod", Map.of(variable, "5")).withPropertyValues(property + "=" + value)
                .run(context -> assertThat(context.getStartupFailure())
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining(property).hasNoCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "invalid"})
    void rejectsInvalidSameSiteBeforeRefresh(String value) {
        config("dev", Map.of("REFRESH_COOKIE_SAME_SITE", value))
                .run(context -> assertThat(context.getStartupFailure())
                        .isInstanceOf(IllegalStateException.class).hasNoCause());
    }

    @Test
    void rejectsBlankPaymentLinkUrlBeforeRefresh() {
        config("dev", Map.of("PAYMENT_LINK_URL", ""))
                .run(context -> assertThat(context.getStartupFailure())
                        .isInstanceOf(IllegalStateException.class).hasNoCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void acceptsDefaultAndExplicitLifetimesWithTheirUnits(String profile) {
        ApplicationContextRunner runner = config(profile, Map.of()).withUserConfiguration(
                RefreshTokenConfiguration.class, JwtConfiguration.class, PaymentLinkConfiguration.class);
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RefreshTokenProperties.class).tokenLifetime()).isEqualTo(Duration.ofDays(14));
            assertThat(context.getBean(JwtProperties.class).tokenLifetime()).isEqualTo(Duration.ofHours(8));
            assertThat(context.getBean(JwtProperties.class).accessTokenLifetime()).isEqualTo(Duration.ofMinutes(15));
            assertThat(context.getBean(PaymentLinkProperties.class).linkValidity()).isEqualTo(Duration.ofHours(24));
        });
        runner.withPropertyValues("application.security.refresh-token-days=21",
                "application.security.jwt.token-lifetime=PT30M",
                "application.security.jwt.access-token-lifetime=1ns",
                "payment.link-validity-hours=2d").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RefreshTokenProperties.class).tokenLifetime()).isEqualTo(Duration.ofDays(21));
            assertThat(context.getBean(JwtProperties.class).tokenLifetime()).isEqualTo(Duration.ofMinutes(30));
            assertThat(context.getBean(JwtProperties.class).accessTokenLifetime()).isEqualTo(Duration.ofNanos(1));
            assertThat(context.getBean(PaymentLinkProperties.class).linkValidity()).isEqualTo(Duration.ofDays(2));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void acceptsRuntimeProfilesWithLocalInfrastructure(String profile) {
        config(profile, Map.of("SPRING_DATASOURCE_URL", "jdbc:mysql://localhost:3306/test", "VALKEY_HOST", "127.0.0.1"))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void ignoresForwardedHeadersByDefaultEvenOnCloudPlatforms(String profile) {
        config(profile, Map.of()).withPropertyValues("spring.main.cloud-platform=kubernetes").run(context -> {
            assertThat(context).hasNotFailed();
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("none");
            assertThat(environment.getProperty("server.tomcat.remoteip.internal-proxies")).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void acceptsNativeStrategyWithExplicitProxies(String profile) {
        config(profile, Map.of("FORWARD_HEADERS_STRATEGY", "native",
                "TRUSTED_PROXY_CIDRS", "192.0.2.10/32, 192.0.2.11/32,2001:db8::/64"))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource({"dev, ''", "dev, '  '", "dev, 192.0.2.10", "prod, ''", "prod, '  '", "prod, 192.0.2.10"})
    void rejectsNativeStrategyWithoutValidProxies(String profile, String proxyCidrs) {
        config(profile, Map.of("FORWARD_HEADERS_STRATEGY", "native", "TRUSTED_PROXY_CIDRS", proxyCidrs))
                .run(context -> assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("server.tomcat.remoteip.internal-proxies").hasNoCause());
    }

    @Test
    void productionRulesForOtherStrategiesDoNotApplyToDevelopment() {
        config("dev", Map.of("FORWARD_HEADERS_STRATEGY", "framework"))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"framework", "", "  ", "invalid", "${UNRESOLVED}"})
    void rejectsOtherProductionStrategies(String strategy) {
        config("prod", Map.of("FORWARD_HEADERS_STRATEGY", strategy, "TRUSTED_PROXY_CIDRS", "192.0.2.10/32"))
                .run(context -> assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("server.forward-headers-strategy").hasNoCause());
    }

    @Test
    void validatesAdditionalTrustedProxiesInProduction() {
        ApplicationContextRunner runner = config("prod",
                Map.of("FORWARD_HEADERS_STRATEGY", "native", "TRUSTED_PROXY_CIDRS", "192.0.2.10/32"));
        runner.withPropertyValues("server.tomcat.remoteip.trusted-proxies=192.0.2.20/32")
                .run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("server.tomcat.remoteip.trusted-proxies=.*")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("server.tomcat.remoteip.trusted-proxies").hasNoCause());
    }

    /** Two of these settings make Tomcat read forwarded headers even if the strategy is none. */
    @ParameterizedTest
    @CsvSource({"remote-ip-header, X-Forwarded-For", "protocol-header, X-Forwarded-Proto",
            "internal-proxies, 192.0.2.10/32", "trusted-proxies, 192.0.2.10/32"})
    void rejectsProxySettingsInProductionWithoutNativeStrategy(String setting, String value) {
        String property = "server.tomcat.remoteip." + setting;
        config("prod", Map.of()).withPropertyValues(property + "=" + value)
                .run(context -> assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(property).hasNoCause());
    }

    @Test
    void proxyErrorsDoNotDiscloseTheConfiguredValue() {
        String marker = UUID.randomUUID().toString();
        for (String variable : new String[]{"FORWARD_HEADERS_STRATEGY", "TRUSTED_PROXY_CIDRS"}) {
            Map<String, Object> variables = new HashMap<>(Map.of("FORWARD_HEADERS_STRATEGY", "native"));
            variables.put(variable, marker);
            config("prod", variables).run(context ->
                    assertThat(Throwables.getStackTrace(context.getStartupFailure())).doesNotContain(marker));
        }
    }

    @Test
    void acceptsIndependentPaymentUrlsAndComposeDdlMode() {
        runtime("prod", Map.of("STRIPE_SUCCESS_URL", "https://shop.example/complete",
                "STRIPE_CANCEL_URL", "https://shop.example/back", "PAYMENT_LINK_URL", "https://retry.example/pay"))
                .withPropertyValues("spring.jpa.hibernate.ddl-auto=none")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void requiresThePaymentBaseWhenOneRedirectIsMissing() {
        runtime("prod", Map.of("STRIPE_SUCCESS_URL", "https://shop.example/complete",
                "PAYMENT_LINK_URL", "https://retry.example/pay")).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("STRIPE_CANCEL_URL"));
    }

    @Test
    void acceptsLiveModeInProductionWithoutOptInAndExplicitDatabaseCredentials() {
        config("prod", Map.of("STRIPE_SECRET_KEY", "rk_live_" + UUID.randomUUID(),
                "STRIPE_ALLOW_TEST_KEYS", "false", "MYSQL_PASSWORD", "", "MYSQL_USERNAME", "",
                "SPRING_DATASOURCE_USERNAME", UUID.randomUUID().toString(),
                "SPRING_DATASOURCE_PASSWORD", UUID.randomUUID().toString()))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource({"REFRESH_COOKIE_SECURE,false,refresh-cookie-secure",
            "REFRESH_COOKIE_SAME_SITE,Lax,refresh-cookie-same-site",
            "SPRING_FLYWAY_LOCATIONS,classpath:db/dev-migration,spring.flyway.locations",
            "SPRING_FLYWAY_ENABLED,false,spring.flyway.enabled",
            "SPRING_JPA_SHOW_SQL,true,spring.jpa.show-sql",
            "SPRING_JPA_HIBERNATE_DDL_AUTO,update,ddl-auto",
            "SPRINGDOC_SWAGGERUI_ENABLED,true,springdoc.swagger-ui.enabled",
            "SPRINGDOC_APIDOCS_ENABLED,true,springdoc.api-docs.enabled",
            "STRIPE_ALLOW_TEST_KEYS,false,STRIPE_ALLOW_TEST_KEYS",
            "STRIPE_ALLOW_TEST_KEYS,invalid,stripe.allow-test-keys",
            "FRONTEND_URL,http://shop.example,FRONTEND_URL",
            "PUBLIC_BACKEND_URL,https://127.0.0.1,PUBLIC_BACKEND_URL",
            "STRIPE_SUCCESS_URL,http://shop.example,STRIPE_SUCCESS_URL",
            "STRIPE_CANCEL_URL,https://localhost,STRIPE_CANCEL_URL",
            "STRIPE_ALLOW_TEST_KEYS,yes,STRIPE_ALLOW_TEST_KEYS"})
    void rejectsUnsafeProductionEnvironmentOverrides(String name, String value, String expected) {
        config("prod", Map.of(name, value)).run(context -> assertThat(context.getStartupFailure())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(expected).hasNoCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.security.refresh-cookie-secure=false",
            "application.security.refresh-cookie-same-site=Strict", "springdoc.api-docs.enabled=true",
            "springdoc.swagger-ui.enabled=true", "spring.flyway.locations[0]=classpath:db/dev-migration",
            "spring.flyway.locations=classpath:db/migration,classpath:db/dev-migration",
            "spring.jpa.properties.hibernate.show_sql=true", "spring.jpa.properties.hibernate.hbm2ddl.auto=create",
            "spring.jpa.properties.jakarta.persistence.schema-generation.database.action=drop",
            "payment.link-url=https://[::1]",
            "stripe.api-base-url=https://api.stripe.com.example", "stripe.success-url=/success",
            "spring.security.oauth2.client.registration.google.redirect-uri=https://other.example/login/oauth2/code/google",
            "spring.security.oauth2.client.registration.github.redirect-uri=https://api.example/login/oauth2/code/google"})
    void rejectsDirectOverridesOfProductionSettings(String override) {
        config("prod", Map.of()).withPropertyValues(override)
                .run(context -> assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL_PASSWORD", "MAIL_USERNAME", "STRIPE_WEBHOOK_SECRET", "PAYMENT_LINK_SECRET",
            "GOOGLE_RECAPTCHA_SECRET", "GITHUB_CLIENT_ID", "JWT_SECRET_KEY"})
    void rejectsBlankCredentials(String name) {
        config("dev", Map.of(name, "  ")).run(context -> assertThat(context.getStartupFailure())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Missing credential"));
    }

    @Test
    void rejectsInsecureSameSiteNoneBeforeRefreshingDev() {
        config("dev", Map.of("REFRESH_COOKIE_SAME_SITE", "None"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("application.security").hasNoCause());
    }

    @Test
    void errorsDoNotDiscloseInvalidUrlsOrSigningKeys() {
        String marker = UUID.randomUUID().toString();
        config("prod", Map.of("STRIPE_SUCCESS_URL", "https://example.org/bad path?value=" + marker)).run(context -> {
            assertThat(context.getStartupFailure()).hasMessageContaining("STRIPE_SUCCESS_URL");
            assertThat(Throwables.getStackTrace(context.getStartupFailure())).doesNotContain(marker);
        });
        String weak = Base64.getEncoder().encodeToString(new byte[12]);
        config("dev", Map.of("JWT_SECRET_KEY", weak)).run(context -> {
            assertThat(context.getStartupFailure()).hasMessageContaining("JWT_SECRET_KEY");
            assertThat(Throwables.getStackTrace(context.getStartupFailure())).doesNotContain(weak);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void testBootstrapRejectsRuntimeProfiles(String profile) {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=" + profile)
                .withInitializer(new TestStartupConfigurationInitializer())
                .run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("Tests require"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"test", "integration-test"})
    void testProfilesCannotAcceptLiveApiKeys(String profile) {
        new ApplicationContextRunner()
                .withPropertyValues("spring.config.location=file:./src/test/resources/",
                        "spring.profiles.active=" + profile, "stripe.secret-key=rk_live_" + UUID.randomUUID())
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withInitializer(new TestStartupConfigurationInitializer())
                .run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("Live Stripe"));
    }
}
