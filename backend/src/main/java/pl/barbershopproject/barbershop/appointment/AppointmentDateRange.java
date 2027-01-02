package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Half-open salon dates whose two midnight parameters can be bound to MySQL DATETIME.
 * Storage bounds also apply to historical queries, independently of the booking horizon.
 *
 * @param from first included salon date
 * @param toExclusive first excluded salon date
 */
record AppointmentDateRange(LocalDate from, LocalDate toExclusive) {
    private static final LocalDate FIRST_SQL_DATE = LocalDate.of(1000, 1, 1);
    private static final LocalDate LAST_SQL_DATE = LocalDate.of(9999, 12, 31);
    private static final int MAX_CALENDAR_DAYS = 42;

    /** @throws InvalidAppointmentRequestException for missing, empty, reversed or unbindable bounds */
    AppointmentDateRange {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)
                || from.isBefore(FIRST_SQL_DATE) || toExclusive.isAfter(LAST_SQL_DATE)) {
            throw new InvalidAppointmentRequestException("Invalid range");
        }
    }

    /** The requested calendar grid is shorter than the optional nearest-start search. */
    void validateCalendarLength() {
        if (ChronoUnit.DAYS.between(from, toExclusive) > MAX_CALENDAR_DAYS) {
            throw new InvalidAppointmentRequestException("Expected a supported calendar range of 1 to 42 days");
        }
    }

    /** The overlap query looks back by up to one service and buffer before the first midnight. */
    void validateOverlapQuery() {
        validateCalendarLength();
        if (from.equals(FIRST_SQL_DATE)) {
            throw new InvalidAppointmentRequestException("Invalid range");
        }
    }
}
