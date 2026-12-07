package pl.barbershopproject.barbershop.payment.link;

import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

@Validated
@ConfigurationProperties("payment")
public record PaymentLinkProperties(
        @NotBlank String linkSecret,
        @NotBlank String linkUrl,
        @Name("link-validity-hours") @DefaultValue("24") @DurationUnit(ChronoUnit.HOURS)
        @DurationMin(nanos = 1) Duration linkValidity
) {
    @Override
    public String toString() {
        return "PaymentLinkProperties[redacted]";
    }
}
