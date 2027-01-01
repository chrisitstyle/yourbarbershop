package pl.barbershopproject.barbershop.config.jackson;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/** Reads dates with the module registered in the application's mapper. */
class StrictTemporalDeserializerTest {

    private final JsonMapper mapper = JsonMapper.builder()
            .addModule(new DateTimeJacksonConfig().strictDateTimeModule())
            .build();

    @ParameterizedTest
    @CsvSource({
            "2026-02-05T10:00, 2026-02-05T10:00:00",
            "2026-02-05T10:00:00, 2026-02-05T10:00:00",
            "2026-02-05T10:00:00.0, 2026-02-05T10:00:00",
            "2026-02-05T10:00:00.000000000, 2026-02-05T10:00:00",
            "2026-02-05T10:00:30.5, 2026-02-05T10:00:30.5",
            "2026-02-05T10:00:00.123456789, 2026-02-05T10:00:00.123456789",
            "2028-02-29T00:00:00, 2028-02-29T00:00:00",
            "2000-02-29T23:59:59.999999999, 2000-02-29T23:59:59.999999999",
            "0000-01-01T00:00, 0000-01-01T00:00:00",
            "9999-12-31T23:59, 9999-12-31T23:59:00",
            // Both values are valid without a time zone, although clocks change then in Warsaw.
            "2026-03-29T02:30:00, 2026-03-29T02:30:00",
            "2026-10-25T02:30:00, 2026-10-25T02:30:00"
    })
    void documentedDateTimeIsRead(String text, LocalDateTime expected) {
        assertThat(text).matches(SALON_LOCAL_DATE_TIME_PATTERN);
        assertThat(mapper.readValue(quoted(text), LocalDateTime.class)).isEqualTo(expected);
    }

    /** None of these values matches the pattern published in OpenAPI. */
    @ParameterizedTest
    @ValueSource(strings = {
            "2026-02-05T10:00:00Z", "2026-02-05T10:00Z", "2026-02-05T10:00:00.000Z", "2026-02-05T10:00:00z",
            "2026-02-05T10:00:00+00:00", "2026-02-05T10:00:00+01:00", "2026-02-05T10:00:00-05:00",
            "2026-02-05T10:00:00[Europe/Warsaw]", "2026-02-05T10:00:00+01:00[Europe/Warsaw]",
            " 2026-02-05T10:00:00", "2026-02-05T10:00:00 ", "2026-02-05T10:00:00\t", "2026-02-05t10:00:00",
            "2026-02-05 10:00:00", "2026-02-05", "2026-02-05T10", "2026-02-05T10:00:", "2026-02-05T10:00:00.",
            "2026-02-05T10:00:00,000", "2026-02-05T10:00:00.0000000000", "2026-2-5T10:00:00", "26-02-05T10:00:00",
            "+2026-02-05T10:00:00", "05.02.2026 10:00", "1770282000"
    })
    void undocumentedDateTimeIsRejected(String text) {
        assertThat(text).doesNotMatch(SALON_LOCAL_DATE_TIME_PATTERN);
        assertRejected(quoted(text), LocalDateTime.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-02-29T10:00:00", "1900-02-29T10:00:00", "2026-02-30T10:00:00", "2026-04-31T10:00:00",
            "2026-00-05T10:00:00", "2026-13-01T10:00:00", "2026-02-00T10:00:00", "2026-02-05T24:00:00",
            "2026-02-05T25:00:00", "2026-02-05T10:60:00", "2026-02-05T10:00:60"
    })
    void dateTimeThatDoesNotExistIsRejected(String text) {
        assertRejected(quoted(text), LocalDateTime.class);
    }

    /** The booking rules decide about these years, as they do about any other date beyond the horizon. */
    @Test
    void yearAbove9999RemainsReadable() {
        assertThat(mapper.readValue("\"+10000-01-01T12:00\"", LocalDateTime.class))
                .isEqualTo(LocalDateTime.of(10_000, 1, 1, 12, 0));
        assertThat(mapper.readValue("\"+10000-01-01\"", LocalDate.class)).isEqualTo(LocalDate.of(10_000, 1, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-05", "2028-02-29", "0000-01-01", "9999-12-31"})
    void documentedDateIsRead(String text) {
        assertThat(mapper.readValue(quoted(text), LocalDate.class)).isEqualTo(LocalDate.parse(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-02-05T00:00:00", "2026-02-05T23:30:00Z", "2026-02-05Z", "2026-02-05+01:00", " 2026-02-05",
            "2026-02-05 ", "20260205", "2026-2-5", "05.02.2026", "2/5/26", "20489", "+2026-02-05",
            "2026-02-29", "2026-02-30", "2026-13-01", "2026-02-00"
    })
    void otherDateTextIsRejected(String text) {
        assertRejected(quoted(text), LocalDate.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[]", "[2026,2,5]", "[2026,2,5,10,0]", "[2026,2,5,10,0,0,0]", "[\"2026-02-05\"]",
            "[\"2026-02-05T10:00:00\"]", "20489", "1770282000", "1770282000.5", "true", "{}"
    })
    void jsonOtherThanTextIsRejected(String json) {
        assertRejected(json, LocalDate.class);
        assertRejected(json, LocalDateTime.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \"", "\"\\t\""})
    void emptyValueIsNullSoThatRequiredFieldsAreValidated(String json) {
        assertThat(mapper.readValue(json, LocalDate.class)).isNull();
        assertThat(mapper.readValue(json, LocalDateTime.class)).isNull();
    }

    @Test
    void writingIsUnchanged() {
        List<Object> values = List.of(LocalDate.of(2026, 2, 5), LocalDateTime.of(2026, 2, 5, 10, 0),
                LocalDateTime.of(2026, 2, 5, 10, 0, 0, 500_000_000));

        assertThat(mapper.writeValueAsString(values))
                .isEqualTo(JsonMapper.builder().build().writeValueAsString(values))
                .isEqualTo("[\"2026-02-05\",\"2026-02-05T10:00:00\",\"2026-02-05T10:00:00.5\"]");
    }

    private void assertRejected(String json, Class<?> type) {
        assertThatExceptionOfType(MismatchedInputException.class)
                .isThrownBy(() -> mapper.readValue(json, type))
                .satisfies(exception -> assertThat(exception.getOriginalMessage())
                        .startsWith("Expected")
                        .doesNotContain(json.replace("\"", "")));
    }

    private String quoted(String text) {
        return mapper.writeValueAsString(text);
    }
}
