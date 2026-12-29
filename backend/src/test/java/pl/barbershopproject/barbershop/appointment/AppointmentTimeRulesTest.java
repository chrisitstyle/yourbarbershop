package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.StartGrid;
import pl.barbershopproject.barbershop.appointment.SalonOpeningHoursProperties.DayHours;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.time.LocalTime.of;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Checks the shared salon-local timing contract without Spring, persistence or a system clock. */
class AppointmentTimeRulesTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 28);
    private static final LocalDateTime BEFORE_OPENING = MONDAY.atTime(8, 0);
    private final AppointmentTimeRules rules = rulesFor(MONDAY, new DayHours(false, of(9, 5), of(20, 0)));

    private static AppointmentTimeRules rulesFor(LocalDate date, DayHours hours) {
        var schedule = new SalonOpeningHoursProperties(Map.of(date.getDayOfWeek(), hours));
        return new AppointmentTimeRules(new SalonOpeningHoursService(schedule));
    }

    @ParameterizedTest
    @CsvSource({"SLOT, 09:05, 5, 131", "CUSTOMER, 09:15, 15, 43"})
    void roundsOpeningToTheGridAndExcludesClosing(StartGrid grid, LocalTime first, int step, int count) {
        var candidates = rules.candidateStarts(MONDAY, grid).toList();

        assertThat(candidates).hasSize(count);
        for (int i = 0; i < count; i++) {
            assertThat(candidates.get(i)).isEqualTo(MONDAY.atTime(first).plusMinutes((long) i * step));
        }
        // The last start stays visible even when the requested service cannot finish before closing.
        assertThat(rules.isAvailable(candidates.getLast(), 30, BEFORE_OPENING, Set.of(), grid)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "SLOT,     09:00, false",
            "SLOT,     09:05, true",
            "CUSTOMER, 09:05, false",
            "CUSTOMER, 09:15, true",
            "SLOT,     09:16, false",
            "CUSTOMER, 09:16, false",
            "SLOT,     09:15:01, false",
            "CUSTOMER, 09:15:00.000000001, false",
            "SLOT,     09:15:00.000000001, false",
            "CUSTOMER, 09:15:59, false",
            "SLOT,     20:00, false"
    })
    void readAndWriteAgreeOnOpeningGridAndPrecision(StartGrid grid, LocalTime time, boolean allowed) {
        LocalDateTime start = MONDAY.atTime(time);
        assertThat(rules.fitsSchedule(start, 5, BEFORE_OPENING, grid)).isEqualTo(allowed);
        assertThat(rules.isAvailable(start, 5, BEFORE_OPENING, Set.of(), grid)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @EnumSource(StartGrid.class)
    void startMustBeStrictlyAfterTheReferenceTime(StartGrid grid) {
        LocalDateTime start = MONDAY.atTime(10, 0);
        assertThat(rules.fitsSchedule(start, 30, start.minusNanos(1), grid)).isTrue();
        assertThat(rules.fitsSchedule(start, 30, start, grid)).isFalse();
        assertThat(rules.isAvailable(start, 30, start, Set.of(), grid)).isFalse();
        assertThat(rules.fitsSchedule(start, 30, start.plusNanos(1), grid)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "SLOT,     19:55,   5,  0,  1, true",
            "CUSTOMER, 19:15,  35, 10,  9, true",
            "CUSTOMER, 19:30,  30, 10,  8, false",
            "SLOT,     19:00,  35, 30, 13, false",
            "CUSTOMER, 16:30, 180, 30, 42, true",
            "SLOT,     17:05, 180,  0, 36, false"
    })
    void bufferExtendsTheSameFiveMinuteIntervalUsedForClosing(
            StartGrid grid, LocalTime time, int duration, int buffer, int unitCount, boolean fits) {
        LocalDateTime start = MONDAY.atTime(time);
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(duration, buffer);

        assertThat(occupiedMinutes).isEqualTo(unitCount * 5);
        assertThat(rules.fitsSchedule(start, occupiedMinutes, BEFORE_OPENING, grid)).isEqualTo(fits);
        assertThat(rules.isAvailable(start, occupiedMinutes, BEFORE_OPENING, Set.of(), grid)).isEqualTo(fits);
        var units = AppointmentTimeRules.unitStarts(start, occupiedMinutes).toList();
        assertThat(units).hasSize(unitCount);
        for (int i = 0; i < unitCount; i++) {
            assertThat(units.get(i)).isEqualTo(start.plusMinutes(5L * i));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "09:15, true", "09:20, false", "10:00, false",
            "10:30, false", "10:35, false", "10:40, false", "10:45, true"
    })
    void adjacentBookingsFitButEvenOneSharedBufferUnitBlocksTheStart(LocalTime otherStart, boolean available) {
        // Both bookings occupy 45 minutes. The proposed service ends at 10:35 and its buffer at 10:45.
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(35, 10);
        var occupied = Set.copyOf(AppointmentTimeRules.unitStarts(MONDAY.atTime(otherStart), occupiedMinutes).toList());
        assertThat(rules.isAvailable(MONDAY.atTime(10, 0), occupiedMinutes, BEFORE_OPENING, occupied,
                StartGrid.CUSTOMER)).isEqualTo(available);
    }

    @ParameterizedTest
    @CsvSource({"30, 3", "35, 2", "65, 1"})
    void independentCapacitySkipsOverlapsButAllowsTouchingVisits(int occupiedMinutes, int expectedCapacity) {
        List<LocalDateTime> starts = List.of(MONDAY.atTime(9, 0), MONDAY.atTime(9, 15),
                MONDAY.atTime(9, 30), MONDAY.atTime(10, 0));

        assertThat(AppointmentTimeRules.independentCapacity(starts, occupiedMinutes)).isEqualTo(expectedCapacity);
    }

    @Test
    void closedDayHasNoCandidatesAndCannotBeBooked() {
        var closed = rulesFor(MONDAY, new DayHours(true, null, null));
        assertThat(closed.isClosed(MONDAY)).isTrue();
        assertThat(closed.candidateStarts(MONDAY, StartGrid.SLOT)).isEmpty();
        assertThat(closed.fitsSchedule(MONDAY.atTime(12, 0), 30, BEFORE_OPENING, StartGrid.CUSTOMER)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-31", "2028-02-29", "2027-04-30"})
    void aBufferCannotSpillIntoTheNextDate(LocalDate date) {
        var lateHours = rulesFor(date, new DayHours(false, of(19, 0), of(23, 55)));
        LocalDateTime start = date.atTime(23, 30);
        assertThat(lateHours.fitsSchedule(start, 25, date.atStartOfDay(), StartGrid.CUSTOMER)).isTrue();
        assertThat(lateHours.fitsSchedule(start, 35, date.atStartOfDay(), StartGrid.CUSTOMER)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "2026-03-29T00:59:59Z, 2026-03-29T01:59:59, true",
            "2026-03-29T01:00:00Z, 2026-03-29T03:00:00, false",
            "2026-10-25T00:30:00Z, 2026-10-25T02:30:00, true",
            "2026-10-25T01:30:00Z, 2026-10-25T02:30:00, true"
    })
    void usesLocalWallTimeAcrossWarsawClockChanges(Instant instant, LocalDateTime expectedNow, boolean available) {
        LocalDateTime now = LocalDateTime.ofInstant(instant, BUSINESS_ZONE);
        LocalDate date = now.toLocalDate();
        // A synthetic Sunday schedule exposes the transition. The rules receive local DATETIME values.
        var night = rulesFor(date, new DayHours(false, of(1, 45), of(3, 30)));
        assertThat(now).isEqualTo(expectedNow);
        assertThat(night.candidateStarts(date, StartGrid.CUSTOMER)).hasSize(7);
        assertThat(night.isAvailable(date.atTime(3, 0), 30, now, Set.of(), StartGrid.CUSTOMER))
                .isEqualTo(available);
    }
}
