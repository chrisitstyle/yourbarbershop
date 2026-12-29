package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Limits new and rescheduled visits to the end of the next calendar year in Europe/Warsaw.
 * Past times, opening hours and the shorter nearest-start search are checked separately.
 */
@Component
@RequiredArgsConstructor
public class AppointmentBookingPolicy {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu");
    private final Clock clock;

    /**
     * Reads the salon clock once so a year change cannot split a single booking operation.
     * @return the reference time and inclusive upper bound for this operation
     */
    public BookingWindow currentWindow() {
        return windowAt(LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));
    }

    /**
     * Reuses an existing reference time when eligibility has already been evaluated for a move.
     * @param now salon-local time of the operation
     * @return the booking window with the same inclusive horizon as {@link #currentWindow()}
     */
    static BookingWindow windowAt(LocalDateTime now) {
        LocalDate lastBookableDate = now.toLocalDate().plusYears(1).with(TemporalAdjusters.lastDayOfYear());
        return new BookingWindow(now, lastBookableDate);
    }

    /**
     * Immutable booking horizon for one operation.
     * @param now salon-local reference time
     * @param lastBookableDate last permitted day, inclusive
     */
    public record BookingWindow(LocalDateTime now, LocalDate lastBookableDate) {
        /**
         * Checks the inclusive upper bound only. Earlier dates are handled by the caller.
         *
         * @param requestedDate proposed salon-local visit date
         * @throws IllegalArgumentException if the date exceeds the booking horizon
         */
        public void validateBookingDate(LocalDate requestedDate) {
            if (requestedDate.isAfter(lastBookableDate)) {
                throw new IllegalArgumentException("Rezerwacja jest możliwa maksymalnie do "
                        + DATE_FORMAT.format(lastBookableDate) + ".");
            }
        }

        /**
         * Applies the same upper bound to a complete calendar month.
         *
         * @param requestedMonth salon month, always either wholly within or wholly beyond the upper bound
         * @throws IllegalArgumentException if it is later than December of next year
         */
        void validateBookingMonth(YearMonth requestedMonth) {
            validateBookingDate(requestedMonth.atDay(1));
        }

        /** A legacy appointment may retain its start, including when only the service changes. */
        void validateStartChange(LocalDateTime originalStart, LocalDateTime requestedStart) {
            if (!originalStart.equals(requestedStart)) {
                validateBookingDate(requestedStart.toLocalDate());
            }
        }
    }
}
