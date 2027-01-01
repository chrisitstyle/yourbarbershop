package pl.barbershopproject.barbershop.config;

import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class TimeConfig {

    /** Local appointment dates and times are expressed in the salon's time zone. */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Warsaw");

    /**
     * Format of dates in URL parameters, the same for every client language. Without an explicit pattern, Spring MVC
     * also reads localized dates such as {@code 2/5/26}, while its ISO date format ignores an offset or {@code Z}.
     */
    public static final String ISO_LOCAL_DATE_PATTERN = "uuuu-MM-dd";

    /**
     * Evaluates temporal constraints against the injected clock in the salon's zone.
     * A local visit time must be strictly after the current salon time to satisfy {@code @Future}.
     */
    @Bean
    ValidationConfigurationCustomizer validationClock(Clock clock) {
        return configuration -> configuration.clockProvider(() -> clock.withZone(BUSINESS_ZONE));
    }
}
