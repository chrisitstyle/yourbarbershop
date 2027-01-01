package pl.barbershopproject.barbershop.payment.stripe.webhook;

import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;

@Component
public class StripeWebhookSignatureVerifier {

    private static final long DEFAULT_TOLERANCE_SECONDS = 300;
    private static final String INVALID_SIGNATURE_MESSAGE = "Niepoprawny podpis webhooka Stripe";

    private final String webhookSecret;
    private final Clock clock;

    public StripeWebhookSignatureVerifier(StripeProperties stripeProperties, Clock clock) {
        this.webhookSecret = stripeProperties.webhookSecret();
        this.clock = clock;
    }

    public void verify(String payload, String stripeSignatureHeader) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalStateException("Brakuje konfiguracji stripe.webhook-secret");
        }

        if (stripeSignatureHeader == null || stripeSignatureHeader.isBlank()) {
            throw new IllegalArgumentException("Brakuje nagłówka Stripe-Signature");
        }

        String timestamp = extractPart(stripeSignatureHeader, "t");
        String signature = extractPart(stripeSignatureHeader, "v1");

        long eventTimestamp = parseTimestamp(timestamp);
        long age = Math.abs(Instant.now(clock).getEpochSecond() - eventTimestamp);

        if (age > DEFAULT_TOLERANCE_SECONDS) {
            throw new IllegalArgumentException("Webhook Stripe jest zbyt stary");
        }

        String signedPayload = timestamp + "." + payload;
        String expectedSignature = hmacSha256(signedPayload, webhookSecret);

        if (!MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8)
        )) {
            throw new IllegalArgumentException(INVALID_SIGNATURE_MESSAGE);
        }
    }

    private static long parseTimestamp(String timestamp) {
        try {
            return Long.parseLong(timestamp);
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(INVALID_SIGNATURE_MESSAGE);
        }
    }

    private String extractPart(String header, String key) {
        return Arrays.stream(header.split(","))
                .map(String::trim)
                .filter(part -> part.startsWith(key + "="))
                .map(part -> part.substring((key + "=").length()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Niepoprawny nagłówek Stripe-Signature"));
    }

    private String hmacSha256(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));

            byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));

            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }

            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Nie udało się zweryfikować podpisu Stripe", exception);
        }
    }
}
