package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import pl.barbershopproject.barbershop.appointment.SalonOpeningHoursProperties.DayHours;
import pl.barbershopproject.barbershop.config.TimeConfig;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class SalonOpeningHoursServiceTest {

    private static final String PREFIX = "salon.opening-hours.days.";

    private Properties schedule() throws IOException {
        Properties properties = PropertiesLoaderUtils.loadProperties(
                new FileSystemResource("src/main/resources/application.properties"));
        properties.keySet().removeIf(key -> !key.toString().startsWith(PREFIX));
        return properties;
    }

    private ApplicationContextRunner context(Properties properties) {
        return new ApplicationContextRunner().withUserConfiguration(SalonOpeningHoursService.class)
                .withPropertyValues(properties.stringPropertyNames().stream()
                        .map(key -> key + "=" + properties.getProperty(key)).toArray(String[]::new));
    }

    @Test
    void bindsEveryDayFromRuntimeConfiguration() throws IOException {
        context(schedule()).run(ctx -> {
            var service = ctx.getBean(SalonOpeningHoursService.class);
            LocalDate monday = LocalDate.of(2026, 12, 21);
            for (int i = 0; i < 5; i++) {
                assertThat(service.hoursFor(monday.plusDays(i)))
                        .isEqualTo(new DayHours(false, LocalTime.of(9, 0), LocalTime.of(20, 0)));
            }
            assertThat(service.hoursFor(monday.plusDays(5)))
                    .isEqualTo(new DayHours(false, LocalTime.of(10, 0), LocalTime.of(18, 0)));
            assertThat(service.hoursFor(monday.plusDays(6))).isEqualTo(new DayHours(true, null, null));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sunday.closed", "sunday.closed=false", "sunday.open=10:00", "sunday.close=18:00",
            "monday.open", "monday.close", "monday.closed=true", "monday.open=20:00",
            "monday.close=08:55", "monday.open=09:01", "monday.close=19:59",
            "monday.open=09:00:01", "monday.close=20:00:00.001", "monday.open=24:00",
            "monday.close=invalid", "monday.opens=09:00", "unknown.closed=true"
    })
    void rejectsInvalidConfigurationAtStartup(String change) throws IOException {
        Properties properties = schedule();
        String[] parts = change.split("=");
        if (parts.length == 1) {
            properties.remove(PREFIX + parts[0]);
        } else {
            properties.setProperty(PREFIX + parts[0], parts[1]);
        }
        context(properties).run(ctx -> assertThat(ctx.getStartupFailure())
                .hasCauseInstanceOf(ConfigurationPropertiesBindException.class));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-21T09:00, 2026-12-21T20:00, true",
            "2026-12-21T08:55, 2026-12-21T09:30, false",
            "2026-12-21T19:20, 2026-12-21T20:05, false",
            "2026-12-21T19:20, 2026-12-22T09:05, false",
            "2026-12-21T10:00, 2026-12-21T10:00, false",
            "2026-12-21T10:00, 2026-12-21T09:55, false",
            "2026-12-26T10:00, 2026-12-26T18:00, true",
            "2026-12-26T09:55, 2026-12-26T10:05, false",
            "2026-12-27T12:00, 2026-12-27T13:00, false"
    })
    void checksEntireLocalInterval(LocalDateTime start, LocalDateTime end, boolean expected) throws IOException {
        context(schedule()).run(ctx -> assertThat(ctx.getBean(SalonOpeningHoursService.class)
                .isWithinOpeningHours(start, end)).isEqualTo(expected));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-03-28T09:00:00Z, true",
            "2026-03-29T01:00:00Z, false",
            "2026-03-30T07:00:00Z, true",
            "2026-10-24T08:00:00Z, true",
            "2026-10-25T00:30:00Z, false",
            "2026-10-25T01:30:00Z, false",
            "2026-10-26T07:55:00Z, false",
            "2026-10-26T08:00:00Z, true"
    })
    void followsWarsawTimeAcrossClockChanges(Instant instant, boolean expected) throws IOException {
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        LocalDateTime start = LocalDateTime.now(clock.withZone(TimeConfig.BUSINESS_ZONE));
        context(schedule()).run(ctx -> assertThat(ctx.getBean(SalonOpeningHoursService.class)
                .isWithinOpeningHours(start, start.plusMinutes(45))).isEqualTo(expected));
    }
}
