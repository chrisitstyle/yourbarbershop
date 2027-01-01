package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Shared timing rules for availability and reservation writes. All times are salon-local.
 * The caller supplies one reference time and validates the booking horizon separately.
 */
@Component
@RequiredArgsConstructor
final class AppointmentTimeRules {

    /** Error for a start that has elapsed or does not fit the grid and opening hours. */
    static final String UNAVAILABLE_START_MESSAGE = "Wybierz przyszły termin zgodny z siatką godzin pracy salonu";

    /** Duration of one occupied unit and alignment of opening hours, independent of customer start spacing. */
    static final int SLOT_UNIT_MINUTES = 5;

    /** Customers start on quarter hours. Administrators and retained starts may use every slot boundary. */
    @RequiredArgsConstructor
    enum StartGrid {
        CUSTOMER(15),
        SLOT(SLOT_UNIT_MINUTES);

        final int stepMinutes;

        private int minutesToBoundary(LocalDateTime time) {
            return (stepMinutes - time.getMinute() % stepMinutes) % stepMinutes;
        }
    }

    private final SalonOpeningHoursService openingHoursService;

    /** @return whether the salon has no opening interval on this date */
    boolean isClosed(LocalDate date) {
        return openingHoursService.hoursFor(date).closed();
    }

    /** @return the full time the chair is blocked, including the technical buffer */
    static int occupiedMinutes(int durationMinutes, int bufferMinutes) {
        return durationMinutes + bufferMinutes;
    }

    /**
     * Rounds opening up to the first grid boundary and excludes closing.
     * Elapsed and unavailable starts still belong in the daily view.
     */
    Stream<LocalDateTime> candidateStarts(LocalDate date, StartGrid startGrid) {
        var openingHours = openingHoursService.hoursFor(date);
        if (openingHours.closed()) {
            return Stream.empty();
        }

        LocalDateTime opening = date.atTime(openingHours.open());
        LocalDateTime closing = date.atTime(openingHours.close());
        LocalDateTime first = opening.plusMinutes(startGrid.minutesToBoundary(opening));
        return Stream.iterate(first, start -> start.isBefore(closing), start -> start.plusMinutes(startGrid.stepMinutes));
    }

    /** Returns feasible starts in chronological order, including overlapping alternatives. */
    Stream<LocalDateTime> availableStarts(LocalDate date, int occupiedMinutes, LocalDateTime now,
                                         Set<LocalDateTime> occupiedStarts, StartGrid startGrid) {
        return candidateStarts(date, startGrid)
                .filter(start -> isAvailable(start, occupiedMinutes, now, occupiedStarts, startGrid));
    }

    /**
     * For equal-length visits the earliest start also finishes first, leaving the most room
     * for later visits. A start exactly at the previous buffer's end can be used.
     *
     * @param availableStarts feasible starts in chronological order
     * @param occupiedMinutes service duration including the technical buffer
     * @return maximum number of non-overlapping visits
     */
    static int independentCapacity(List<LocalDateTime> availableStarts, int occupiedMinutes) {
        LocalDateTime freeFrom = LocalDateTime.MIN;
        int capacity = 0;
        for (LocalDateTime start : availableStarts) {
            if (start.isBefore(freeFrom)) {
                continue;
            }
            capacity++;
            freeFrom = start.plusMinutes(occupiedMinutes);
        }
        return capacity;
    }

    /** @return whether the start is strictly after the reference time of the operation */
    static boolean isFuture(LocalDateTime start, LocalDateTime now) {
        return start.isAfter(now);
    }

    /**
     * Requires a strictly future, minute-exact start on the requested grid.
     * The service and buffer must fit in one opening interval, possibly ending at closing.
     */
    boolean fitsSchedule(LocalDateTime start, int occupiedMinutes, LocalDateTime now, StartGrid startGrid) {
        return isFuture(start, now) && startGrid.minutesToBoundary(start) == 0
                && start.getSecond() == 0 && start.getNano() == 0
                && openingHoursService.isWithinOpeningHours(start, start.plusMinutes(occupiedMinutes));
    }

    /** Checks the schedule and the supplied snapshot of occupied unit starts without modifying it. */
    boolean isAvailable(LocalDateTime start, int occupiedMinutes, LocalDateTime now,
                        Set<LocalDateTime> occupiedStarts, StartGrid startGrid) {
        return fitsSchedule(start, occupiedMinutes, now, startGrid)
                && unitStarts(start, occupiedMinutes).noneMatch(occupiedStarts::contains);
    }

    /**
     * @param start validated salon-local start
     * @param occupiedMinutes service and buffer in whole five-minute units
     * @return ordered unit starts in [start, start + occupiedMinutes), regardless of the start grid
     */
    static Stream<LocalDateTime> unitStarts(LocalDateTime start, int occupiedMinutes) {
        return IntStream.iterate(0, offset -> offset < occupiedMinutes, offset -> offset + SLOT_UNIT_MINUTES)
                .mapToObj(start::plusMinutes);
    }
}
