package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;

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
         * Checks the inclusive upper bound only. {@link #validateFutureStart} checks the lower bound of a new booking.
         *
         * @param requestedDate proposed salon-local visit date
         * @throws InvalidAppointmentRequestException if the date exceeds the booking horizon
         */
        public void validateBookingDate(LocalDate requestedDate) {
            if (requestedDate.isAfter(lastBookableDate)) {
                throw new InvalidAppointmentRequestException("Rezerwacja jest możliwa maksymalnie do "
                        + DATE_FORMAT.format(lastBookableDate) + ".");
            }
        }

        /**
         * Rejects an elapsed start of a new booking before it is saved. The reservation later checks the complete
         * interval against the same reference time, including the grid and opening hours.
         *
         * @param requestedStart proposed salon-local visit start
         * @throws InvalidAppointmentRequestException if the start is not strictly after the reference time
         */
        public void validateFutureStart(LocalDateTime requestedStart) {
            if (!AppointmentTimeRules.isFuture(requestedStart, now)) {
                throw new InvalidAppointmentRequestException(AppointmentTimeRules.UNAVAILABLE_START_MESSAGE);
            }
        }

        /**
         * Applies the same upper bound to a complete calendar month.
         *
         * @param requestedMonth salon month, always either wholly within or wholly beyond the upper bound
         * @throws InvalidAppointmentRequestException if it is later than December of next year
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
