package pl.barbershopproject.barbershop.config.jackson;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.module.SimpleModule;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Locale;

/**
 * Limits dates read from JSON to the formats documented in OpenAPI. Writing JSON is not affected.
 *
 * <p>Spring Boot adds the module to the shared {@code ObjectMapper}, which also reads stored rescheduling results.</p>
 */
@Configuration
class DateTimeJacksonConfig {

    /**
     * Local date and time with optional seconds and fraction, as in
     * {@code SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN}. Unlike {@code ISO_LOCAL_DATE_TIME}, it rejects
     * a lowercase {@code t}. Negative years and years above 9999 remain readable and are left to the booking rules.
     */
    private static final DateTimeFormatter LOCAL_DATE_TIME_FORMATTER = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendPattern("'T'HH:mm")
            .optionalStart()
            .appendPattern(":ss")
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true)
            .optionalEnd()
            .optionalEnd()
            .toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    /**
     * Replaces the default deserializers of local dates and local date-times.
     *
     * @return module registered by Spring Boot in the application's {@code ObjectMapper}
     */
    @Bean
    JacksonModule strictDateTimeModule() {
        return new SimpleModule("strict-date-time")
                .addDeserializer(LocalDate.class,
                        new StrictTemporalDeserializer<>(
                                LocalDate.class, DateTimeFormatter.ISO_LOCAL_DATE, LocalDate::from))
                .addDeserializer(LocalDateTime.class,
                        new StrictTemporalDeserializer<>(
                                LocalDateTime.class, LOCAL_DATE_TIME_FORMATTER, LocalDateTime::from));
    }
}
