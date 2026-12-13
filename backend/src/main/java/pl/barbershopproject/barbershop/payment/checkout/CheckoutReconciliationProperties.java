package pl.barbershopproject.barbershop.payment.checkout;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties("application.checkout")
public record CheckoutReconciliationProperties(
        @DefaultValue("15m") @DurationMin(seconds = 1) @DurationMax(hours = 23) Duration hold,
        @DefaultValue("1m") @DurationMin(seconds = 1) Duration interval,
        @DefaultValue("50") @Min(1) @Max(500) int batchSize,
        @DefaultValue("6") @Min(1) @Max(100) int maxAttempts,
        @DefaultValue("2m") @DurationMin(seconds = 1) Duration retryDelay,
        @DefaultValue("1h") @DurationMin(seconds = 1) Duration interventionTime) {
}
