package pl.barbershopproject.barbershop.config;

/**
 * OpenAPI representation of salon-local times in Europe/Warsaw.
 * These values have no offset, so the RFC 3339 {@code date-time} format does not apply to them.
 */
public final class SalonLocalDateTimeSchema {

    /** Accepts optional seconds and fractions, but neither an offset nor a {@code Z} suffix. */
    public static final String SALON_LOCAL_DATE_TIME_PATTERN = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2}(\\.\\d{1,9})?)?$";

    public static final String SALON_LOCAL_DATE_TIME_EXAMPLE = "2027-08-17T14:30:00";

    private SalonLocalDateTimeSchema() {
        throw new IllegalStateException("Utility class");
    }
}
