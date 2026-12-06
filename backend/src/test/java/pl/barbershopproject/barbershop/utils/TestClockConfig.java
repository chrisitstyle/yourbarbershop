package pl.barbershopproject.barbershop.utils;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import pl.barbershopproject.barbershop.config.TimeConfig;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

@TestConfiguration
@Import(TimeConfig.class)
public class TestClockConfig {

    @Bean
    @Primary
    public Clock fixedClock() {
        return Clock.fixed(
                Instant.parse("2026-01-16T12:00:00Z"),
                ZoneOffset.UTC
        );
    }
}
