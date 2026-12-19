package pl.barbershopproject.barbershop.payment.stripe;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/** Checkout return URLs must be supplied by the deployment or its test fixture. */
@Validated
@ConfigurationProperties("stripe")
public record StripeProperties(
        @DefaultValue("https://api.stripe.com") @NotNull URI apiBaseUrl,
        @NotBlank String secretKey,
        @NotBlank String webhookSecret,
        @DefaultValue("pln") String currency,
        @NotBlank String successUrl,
        @NotBlank String cancelUrl
) {
    public StripeProperties {
        currency = Objects.requireNonNull(currency, "Waluta nie może być null").trim();
        if (currency.isEmpty()) {
            throw new IllegalArgumentException("Waluta nie może być pusta");
        }
        if (!PaymentAmountConverter.isSupportedCurrency(currency)) {
            throw new IllegalArgumentException("Invalid stripe.currency '" + currency + "'. Only PLN is supported.");
        }
        currency = currency.toUpperCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return "StripeProperties[redacted]";
    }
}
