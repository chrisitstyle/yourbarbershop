package pl.barbershopproject.barbershop.payment.refund;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

@Validated
@ConfigurationProperties("application.refunds.reconciliation")
public record RefundReconciliationProperties(
        @Name("minimum-age-seconds") @DefaultValue("120") @DurationUnit(ChronoUnit.SECONDS)
        @DurationMin Duration minimumRefundAge,
        @Name("delay-ms") @DefaultValue("300000") @DurationUnit(ChronoUnit.MILLIS)
        @DurationMin(millis = 1) Duration reconciliationInterval
) {
}
