package pl.barbershopproject.barbershop.payment.checkout;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable wire parameters, including the complete Stripe header value. */
public record CheckoutPost(String key, Map<String, String> parameters, Instant startedAt) {
    public CheckoutPost {
        parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    public boolean canReplay(Instant now) {
        // Leave an hour for transport delay and clock skew before Stripe's 24-hour minimum.
        return !now.isBefore(startedAt) && now.isBefore(startedAt.plus(Duration.ofHours(23)));
    }
}
