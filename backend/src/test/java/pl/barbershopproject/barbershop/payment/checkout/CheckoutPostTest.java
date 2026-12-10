package pl.barbershopproject.barbershop.payment.checkout;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class CheckoutPostTest {
    @Test
    void freezesOriginalParametersAndRejectsReplayAtCutoff() {
        var parameters = new LinkedHashMap<String, String>();
        parameters.put("success_url", "https://shop.example/old");
        Instant firstAttempt = Instant.parse("2026-03-29T00:55:00Z");
        var snapshot = new CheckoutPost("key", parameters, firstAttempt);
        parameters.put("success_url", "https://shop.example/new");
        assertThat(snapshot.parameters()).containsEntry("success_url", "https://shop.example/old");
        Instant cutoff = firstAttempt.plus(Duration.ofHours(23));
        assertThat(snapshot.canReplay(cutoff.minusNanos(1))).isTrue();
        assertThat(snapshot.canReplay(cutoff)).isFalse();
        assertThat(snapshot.canReplay(cutoff.plusSeconds(3600))).isFalse();
    }
}
