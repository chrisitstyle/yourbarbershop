package pl.barbershopproject.barbershop.auth.refresh;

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
@ConfigurationProperties("application.security")
public record RefreshTokenProperties(
        @Name("refresh-token-days") @DefaultValue("14") @DurationUnit(ChronoUnit.DAYS)
        @DurationMin(nanos = 1) Duration tokenLifetime,
        @Name("refresh-cookie-secure") @DefaultValue("true") boolean secureCookie,
        @Name("refresh-cookie-same-site") @DefaultValue("None") @NotBlank String cookieSameSite
) {
}
