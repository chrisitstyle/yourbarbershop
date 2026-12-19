package pl.barbershopproject.barbershop.config;

import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.web.client.RestClient;
import pl.barbershopproject.barbershop.auth.captcha.CaptchaClientConfig;
import pl.barbershopproject.barbershop.auth.captcha.RecaptchaProperties;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenConfiguration;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenProperties;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkConfiguration;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkProperties;
import pl.barbershopproject.barbershop.payment.refund.RefundReconciliationProperties;
import pl.barbershopproject.barbershop.payment.refund.RefundReconciliationScheduler;
import pl.barbershopproject.barbershop.payment.refund.RefundReconciliationSchedulingConfiguration;
import pl.barbershopproject.barbershop.payment.stripe.StripeConfiguration;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;
import pl.barbershopproject.barbershop.utils.TestClockConfig;

import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ConfigurationPropertiesBindingTest {

    @ParameterizedTest
    @CsvSource({"'', https://yourbarbershop.vercel.app", "prod, https://yourbarbershop.vercel.app",
            "dev, http://localhost:3000", "'dev,prod', https://yourbarbershop.vercel.app"})
    void isolatedWebConfigTrustsLocalhostOnlyForDevEvenWithoutStartupChecks(String profiles, String expected) {
        String conflicting = profiles.equals("dev") ? "https://yourbarbershop.vercel.app" : "http://localhost:3000";
        withEnvironment(Map.of("FRONTEND_URL", conflicting))
                .withPropertyValues("spring.profiles.active=" + profiles, "spring.profiles.default=dev")
                .withUserConfiguration(WebConfig.class)
                .run(context -> assertThat(context.getBean(TrustedFrontend.class).origin()).isEqualTo(expected));
    }

    private final String signingKey = Base64.getEncoder().encodeToString(new byte[32]);
    private final String credential = UUID.randomUUID().toString();

    private ApplicationContextRunner withEnvironment(Map<String, Object> variables) {
        return new ApplicationContextRunner().withInitializer(context -> {
            String sourceName = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            context.getEnvironment().getPropertySources().replace(sourceName,
                    new SystemEnvironmentPropertySource(sourceName, variables));
        });
    }

    private ApplicationContextRunner withRuntimeConfig(Map<String, Object> variables) {
        return withEnvironment(variables)
                .withPropertyValues("spring.config.location=file:./src/main/resources/")
                .withInitializer(new ConfigDataApplicationContextInitializer());
    }

    private ApplicationContextRunner withApplicationProperties() {
        return withRuntimeConfig(Map.of(
                "JWT_SECRET_KEY", signingKey,
                "GOOGLE_RECAPTCHA_SECRET", credential,
                "PAYMENT_LINK_SECRET", credential,
                "STRIPE_SECRET_KEY", credential,
                "STRIPE_WEBHOOK_SECRET", credential,
                "FRONTEND_URL", "https://frontend.example",
                "PAYMENT_LINK_VALIDITY_HOURS", "36",
                "JWT_EXPIRATION_HOURS", "12",
                "JWT_ACCESS_EXPIRATION_MINUTES", "7"))
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withUserConfiguration(CaptchaClientConfig.class, RefreshTokenConfiguration.class,
                        PaymentLinkConfiguration.class, StripeConfiguration.class,
                        JwtConfiguration.class, TestClockConfig.class, JwtService.class);
    }

    /** Checks the deployed profile files independently of the shadowing test configuration. */
    @ParameterizedTest
    @CsvSource({"default, true, None, false", "dev, false, Lax, true", "prod, true, None, false"})
    void shouldBindDeploymentProfilesAndEnvironmentVariables(String profile, boolean secureCookie,
                                                             String sameSite, boolean reconciliationEnabled) {
        withApplicationProperties().withPropertyValues("spring.profiles.active=" + profile).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty("spring.data.redis.repositories.enabled", Boolean.class))
                    .isFalse();
            assertThat(context.getEnvironment().getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
            JwtProperties jwt = context.getBean(JwtProperties.class);
            assertThat(jwt.tokenLifetime()).isEqualTo(Duration.ofHours(12));
            assertThat(jwt.accessTokenLifetime()).isEqualTo(Duration.ofMinutes(7));
            assertThat(jwt.toString()).doesNotContain(signingKey);

            RefreshTokenProperties refresh = context.getBean(RefreshTokenProperties.class);
            assertThat(refresh.tokenLifetime()).isEqualTo(Duration.ofDays(14));
            assertThat(refresh.secureCookie()).isEqualTo(secureCookie);
            assertThat(refresh.cookieSameSite()).isEqualTo(sameSite);
            assertThat(context.getEnvironment().getProperty("application.refunds.reconciliation.enabled", Boolean.class))
                    .isEqualTo(reconciliationEnabled);

            PaymentLinkProperties links = context.getBean(PaymentLinkProperties.class);
            assertThat(links.linkUrl()).isEqualTo("https://frontend.example/payment");
            assertThat(links.linkValidity()).isEqualTo(Duration.ofHours(36));
            assertThat(links.linkSecret().equals(credential)).isTrue();
            assertThat(links.toString()).doesNotContain(credential);

            StripeProperties stripe = context.getBean(StripeProperties.class);
            assertThat(stripe.apiBaseUrl()).isEqualTo(URI.create("https://api.stripe.com"));
            assertThat(stripe.successUrl()).isEqualTo("https://frontend.example/payment/success");
            assertThat(stripe.cancelUrl()).isEqualTo("https://frontend.example/payment/cancel");
            assertThat(stripe.currency()).isEqualTo("PLN");
            assertThat(stripe.secretKey().equals(credential) && stripe.webhookSecret().equals(credential)).isTrue();
            assertThat(stripe.toString()).doesNotContain(credential);

            RecaptchaProperties recaptcha = context.getBean(RecaptchaProperties.class);
            assertThat(recaptcha.secret().equals(credential)).isTrue();
            assertThat(recaptcha.toString()).doesNotContain(credential);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.security.refresh-token-days=0", "payment.link-validity-hours=-1",
            "JWT_ACCESS_EXPIRATION_MINUTES=0", "payment.link-secret=", "google.recaptcha.secret=",
            "stripe.secret-key=", "stripe.webhook-secret=", "application.security.refresh-cookie-same-site=invalid",
            "application.security.refresh-cookie-same-site="})
    void shouldRejectInvalidConfigurationDuringBinding(String property) {
        withApplicationProperties().withPropertyValues(property).run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.security.refresh-token-days", "application.security.jwt.access-token-lifetime",
            "application.security.jwt.token-lifetime", "payment.link-validity-hours"})
    void standardBindingRejectsNonPositiveDurations(String property) {
        for (String value : new String[]{"0", "-1"}) {
            withApplicationProperties().withPropertyValues(property + "=" + value).run(context ->
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
        }
    }

    @Test
    void standardBindingFallsBackForEmptyDefaultedDurations() {
        withApplicationProperties().withPropertyValues("application.security.refresh-token-days=",
                "payment.link-validity-hours=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RefreshTokenProperties.class).tokenLifetime()).isEqualTo(Duration.ofDays(14));
            assertThat(context.getBean(PaymentLinkProperties.class).linkValidity()).isEqualTo(Duration.ofHours(24));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.security.jwt.access-token-lifetime=", "application.security.jwt.token-lifetime=",
            "application.security.refresh-token-days=invalid", "application.security.jwt.access-token-lifetime=invalid",
            "application.security.jwt.token-lifetime=invalid", "payment.link-validity-hours=invalid",
            "application.security.refresh-cookie-same-site=", "payment.link-url="})
    void standardBindingRejectsMalformedOrBlankSettings(String setting) {
        withApplicationProperties().withPropertyValues(setting).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"stripe.secret-key", "stripe.webhook-secret"})
    void shouldRejectMissingStripeCredential(String missingProperty) {
        String configuredProperty = "stripe.secret-key".equals(missingProperty)
                ? "stripe.webhook-secret" : "stripe.secret-key";

        withEnvironment(Map.of()).withUserConfiguration(StripeConfiguration.class)
                .withPropertyValues(configuredProperty + "=" + credential,
                        "stripe.success-url=https://frontend.example/payment/success",
                        "stripe.cancel-url=https://frontend.example/payment/cancel")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(BindValidationException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stripe.success-url", "stripe.cancel-url"})
    void shouldRequireBothCheckoutUrlsWithoutRuntimeConfiguration(String missingProperty) {
        String otherUrl = "stripe.success-url".equals(missingProperty) ? "stripe.cancel-url" : "stripe.success-url";
        withEnvironment(Map.of()).withUserConfiguration(StripeConfiguration.class)
                .withPropertyValues("stripe.secret-key=" + credential, "stripe.webhook-secret=" + credential,
                        otherUrl + "=https://frontend.example/payment")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(BindValidationException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Strict", "Lax", "lAx"})
    void shouldAllowLocalHttpWithSupportedSameSitePolicy(String sameSite) {
        withEnvironment(Map.of()).withUserConfiguration(RefreshTokenConfiguration.class)
                .withPropertyValues("application.security.refresh-cookie-secure=false",
                        "application.security.refresh-cookie-same-site=" + sameSite)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(RefreshTokenProperties.class).cookieSameSite()).isEqualTo(sameSite);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"None", "none", "NONE"})
    void shouldRejectInsecureSameSiteNoneCookie(String sameSite) {
        withEnvironment(Map.of()).withUserConfiguration(RefreshTokenConfiguration.class)
                .withPropertyValues("application.security.refresh-cookie-secure=false",
                        "application.security.refresh-cookie-same-site=" + sameSite)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasRootCauseMessage("SameSite=None requires a secure refresh cookie"));
    }

    @Test
    void shouldRejectMissingJwtSigningKey() {
        withRuntimeConfig(Map.of()).withUserConfiguration(JwtConfiguration.class, JwtService.class, TestClockConfig.class)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }

    @Test
    void shouldRejectWeakJwtSigningKeyWithoutDisclosingIt() {
        String weakSigningKey = Base64.getEncoder().encodeToString(new byte[8]);
        withRuntimeConfig(Map.of("JWT_SECRET_KEY", weakSigningKey))
                .withUserConfiguration(JwtConfiguration.class, JwtService.class, TestClockConfig.class).run(context -> {
                    Throwable startupFailure = context.getStartupFailure();
                    assertThat(startupFailure)
                            .hasRootCauseMessage("JWT_SECRET_KEY must be a Base64-encoded key of at least 256 bits");
                    assertThat(Throwables.getStackTrace(startupFailure)).doesNotContain(weakSigningKey);
                });
    }

    @Test
    void shouldUseLegacyTokenLifetimesByDefault() {
        withRuntimeConfig(Map.of("JWT_SECRET_KEY", signingKey))
                .withUserConfiguration(JwtConfiguration.class, JwtService.class, TestClockConfig.class).run(context -> {
                    assertThat(context).hasNotFailed();
                    JwtProperties jwt = context.getBean(JwtProperties.class);
                    assertThat(jwt.tokenLifetime()).isEqualTo(Duration.ofHours(8));
                    assertThat(jwt.accessTokenLifetime()).isEqualTo(Duration.ofMinutes(15));
                });
    }

    private ApplicationContextRunner withReconciliation() {
        return new ApplicationContextRunner()
                .withBean(RefundReconciliationScheduler.class, () -> mock(RefundReconciliationScheduler.class))
                .withUserConfiguration(RefundReconciliationSchedulingConfiguration.class);
    }

    @Test
    void shouldIgnoreSchedulerSettingsWhenReconciliationIsDisabled() {
        withReconciliation().withPropertyValues("application.refunds.reconciliation.enabled=false",
                "application.refunds.reconciliation.delay-ms=invalid").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RefundReconciliationProperties.class);
        });
    }

    @Test
    void shouldScheduleWithTheConfiguredInitialAndFixedDelay() {
        withReconciliation().withPropertyValues("application.refunds.reconciliation.enabled=true",
                "application.refunds.reconciliation.delay-ms=45678",
                "application.refunds.reconciliation.minimum-age-seconds=0").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RefundReconciliationProperties.class).minimumRefundAge()).isEqualTo(Duration.ZERO);
            var scheduledTasks = context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks();
            assertThat(scheduledTasks).singleElement().satisfies(scheduled -> {
                FixedDelayTask task = (FixedDelayTask) scheduled.getTask();
                assertThat(task.getInitialDelayDuration()).isEqualTo(Duration.ofMillis(45678));
                assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMillis(45678));
            });
        });
    }

    @Test
    void shouldRejectZeroDelayWhenReconciliationIsEnabled() {
        withReconciliation().withPropertyValues("application.refunds.reconciliation.enabled=true",
                "application.refunds.reconciliation.delay-ms=0").run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }
}
