package pl.barbershopproject.barbershop.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripeConfigurationValidatorTest {

    private static Binder properties(String key, boolean allowTestKeys) {
        return new Binder(new MapConfigurationPropertySource(Map.of(
                "stripe.secret-key", key, "stripe.allow-test-keys", allowTestKeys,
                "stripe.webhook-secret", UUID.randomUUID().toString())));
    }

    @ParameterizedTest
    @CsvSource({"sk_live_, PROD", "rk_live_, PROD", "sk_test_, DEV", "rk_test_, DEV",
            "sk_test_, TEST", "rk_test_, INTEGRATION_TEST"})
    void acceptsKeysForTheirEnvironment(String prefix, EnvironmentProfile profile) {
        var binder = properties(prefix + UUID.randomUUID(), false);
        assertThatNoException().isThrownBy(() -> StripeConfigurationValidator.validate(binder, profile));
    }

    @ParameterizedTest
    @EnumSource(value = EnvironmentProfile.class, mode = EnumSource.Mode.EXCLUDE, names = "PROD")
    void neverAllowsLiveKeysOutsideProduction(EnvironmentProfile profile) {
        for (String prefix : new String[]{"sk_live_", "rk_live_"}) {
            String key = prefix + UUID.randomUUID();
            var binder = properties(key, true);
            assertThatThrownBy(() -> StripeConfigurationValidator.validate(binder, profile))
                    .hasMessageContaining("Live Stripe").hasMessageNotContaining(key).hasNoCause();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sk_test_", "rk_test_"})
    void requiresAnExplicitProductionOptIn(String prefix) {
        String key = prefix + UUID.randomUUID();
        var disabled = properties(key, false);
        var enabled = properties(key, true);
        assertThatThrownBy(() -> StripeConfigurationValidator.validate(disabled, EnvironmentProfile.PROD))
                .hasMessageContaining("STRIPE_ALLOW_TEST_KEYS").hasMessageNotContaining(key);
        assertThatNoException().isThrownBy(() -> StripeConfigurationValidator.validate(enabled, EnvironmentProfile.PROD));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "unknown", "sk_live_", "rk_test_", "whsec_example", "pk_test_example"})
    void rejectsBlankIncompleteOrWrongCredentials(String key) {
        var binder = properties(key, false);
        assertThatThrownBy(() -> StripeConfigurationValidator.validate(binder, EnvironmentProfile.DEV))
                .hasMessageContaining("STRIPE_SECRET_KEY").hasNoCause();
    }
}
