package pl.barbershopproject.barbershop.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

@Validated
@ConfigurationProperties("application.security.jwt")
public record JwtProperties(
        @NotBlank String signingSecret,
        @NotNull @DurationUnit(ChronoUnit.HOURS) @DurationMin(nanos = 1) Duration tokenLifetime,
        @NotNull @DurationUnit(ChronoUnit.MINUTES) @DurationMin(nanos = 1) Duration accessTokenLifetime
) {
    @Override
    public String toString() {
        return "JwtProperties[redacted]";
    }
}
