package pl.barbershopproject.barbershop.config.jackson;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalQuery;

/**
 * Reads a date or time only from JSON text that matches the given formatter exactly.
 *
 * <p>By default Jackson also accepts arrays, surrounding spaces, a day number for a date, and a {@code Z} suffix,
 * which it ignores without converting the time. Its strict mode still accepts arrays and surrounding spaces.</p>
 *
 * @param <T> date or time type without an offset
 */
final class StrictTemporalDeserializer<T> extends StdScalarDeserializer<T> {

    private final DateTimeFormatter formatter;
    private final TemporalQuery<T> temporalQuery;

    /**
     * Creates a deserializer for one type.
     *
     * @param temporalType type registered in Jackson
     * @param formatter formatter that defines the accepted text
     * @param temporalQuery conversion of the parsed fields, such as {@code LocalDate::from}
     */
    StrictTemporalDeserializer(Class<T> temporalType, DateTimeFormatter formatter, TemporalQuery<T> temporalQuery) {
        super(temporalType);
        this.formatter = formatter;
        this.temporalQuery = temporalQuery;
    }

    /**
     * Reads the current JSON value. Any value other than blank or matching text is reported as an input mismatch,
     * without repeating the value, because Spring logs the message. Jackson handles JSON null before this method.
     *
     * @param parser parser positioned at the value to read
     * @param context context used to report a value that cannot be read
     * @return the parsed value, or null for blank text, so that Bean Validation reports a missing required field
     */
    @Override
    public T deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(this, "Expected JSON text with a date or time");
        }

        String dateText = parser.getString();
        if (dateText.isBlank()) {
            return null;
        }

        try {
            return formatter.parse(dateText, temporalQuery);
        } catch (DateTimeParseException _) {
            return context.reportInputMismatch(this, "Expected an existing date or time in the documented format");
        }
    }
}
