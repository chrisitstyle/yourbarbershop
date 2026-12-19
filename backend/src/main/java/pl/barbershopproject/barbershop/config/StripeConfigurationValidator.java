package pl.barbershopproject.barbershop.config;

import org.springframework.boot.context.properties.bind.Binder;

import java.util.regex.Pattern;

/** Checks API key mode independently of the webhook signing secret, without contacting Stripe. */
final class StripeConfigurationValidator {

    private static final Pattern TEST_KEY = Pattern.compile("(?:sk|rk)_test_\\S+");
    private static final Pattern LIVE_KEY = Pattern.compile("(?:sk|rk)_live_\\S+");

    private StripeConfigurationValidator() {
    }

    /**
     * Checks secret and restricted API key formats before refresh. Live keys require prod.
     * Test keys in prod require explicit opt-in. Only the test profile may omit the key.
     *
     * @param binder source of the effective API key and test-mode opt-in
     * @param profile sole active environment
     * @throws IllegalStateException if the key is missing, malformed or disallowed for the profile
     */
    static void validate(Binder binder, EnvironmentProfile profile) {
        var configured = binder.bind("stripe.secret-key", String.class);
        if (profile == EnvironmentProfile.TEST && !configured.isBound()) {
            return;
        }
        String key = configured.orElse("");
        if (LIVE_KEY.matcher(key).matches()) {
            if (profile != EnvironmentProfile.PROD) {
                throw new IllegalStateException("Live Stripe keys are forbidden outside prod. Configure a test API key.");
            }
        } else if (TEST_KEY.matcher(key).matches()) {
            if (profile == EnvironmentProfile.PROD && !"true".equalsIgnoreCase(
                    binder.bind("stripe.allow-test-keys", String.class).orElse(""))) {
                throw new IllegalStateException("Stripe test key in prod. Set STRIPE_ALLOW_TEST_KEYS=true "
                        + "(stripe.allow-test-keys) only for deployment checks.");
            }
        } else {
            throw new IllegalStateException("Invalid Stripe API key. Set STRIPE_SECRET_KEY to a secret or restricted API key.");
        }
    }
}
