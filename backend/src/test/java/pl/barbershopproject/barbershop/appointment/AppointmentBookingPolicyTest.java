package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Protects the inclusive calendar-year boundary independently of Spring, persistence and opening hours. */
class AppointmentBookingPolicyTest {
    private static final String MESSAGE = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";
    private final AppointmentBookingPolicy policy = new AppointmentBookingPolicy(
            Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC));

    @ParameterizedTest
    @CsvSource({
            "2026-01-01T00:00:00Z,2027-12-31",
            "2026-12-28T12:00:00Z,2027-12-31",
            "2026-12-31T22:59:59.999999999Z,2027-12-31",
            "2026-12-31T23:00:00Z,2028-12-31",
            "2026-12-31T23:30:00Z,2028-12-31",
            "2027-06-15T12:00:00Z,2028-12-31",
            "2028-02-29T12:00:00Z,2029-12-31",
            "2028-12-31T22:59:59Z,2029-12-31",
            "2029-01-01T00:00:00Z,2030-12-31"
    })
    void horizonFollowsTheWarsawYearEvenWhenTheClockUsesUtc(Instant instant, LocalDate expected) {
        var bookingPolicy = new AppointmentBookingPolicy(Clock.fixed(instant, ZoneOffset.UTC));
        assertThat(bookingPolicy.currentWindow().lastBookableDate()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28", "2026-12-31", "2027-01-01", "2027-12-31"})
    void acceptsDatesThroughTheLastDayOfNextYear(String date) {
        assertThatCode(() -> policy.currentWindow().validateBookingDate(LocalDate.parse(date))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2028-01-01", "9999-12-31", "+999999999-12-31"})
    void rejectsDatesWithoutAddingADayToTheInput(String date) {
        assertThatExceptionOfType(InvalidAppointmentRequestException.class).isThrownBy(() ->
                policy.currentWindow().validateBookingDate(LocalDate.parse(date))).withMessage(MESSAGE);
    }

    /** The clock shows 2026-12-28 13:00 in Warsaw. */
    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28T13:00:00.000000001", "2026-12-28T13:05", "2027-12-31T10:00", "2028-01-01T10:00"})
    void acceptsEveryStartAfterTheReferenceTime(LocalDateTime start) {
        assertThatCode(() -> policy.currentWindow().validateFutureStart(start)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28T13:00", "2026-12-28T12:59:59.999999999", "2025-12-28T13:00", "0001-01-01T10:00",
            "0000-02-29T10:00", "-0001-12-31T10:00", "-999999999-01-01T00:00"})
    void rejectsAStartThatIsNotAfterTheReferenceTime(LocalDateTime start) {
        assertThatExceptionOfType(InvalidAppointmentRequestException.class)
                .isThrownBy(() -> policy.currentWindow().validateFutureStart(start))
                .withMessage("Wybierz przyszły termin zgodny z siatką godzin pracy salonu");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12", "2027-01", "2027-12"})
    void acceptsCompleteMonthsThroughNextDecember(String month) {
        assertThatCode(() -> policy.currentWindow().validateBookingMonth(YearMonth.parse(month))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2028-01", "9999-12"})
    void rejectsMonthsOutsideTheSameHorizon(String month) {
        assertThatExceptionOfType(InvalidAppointmentRequestException.class).isThrownBy(() ->
                policy.currentWindow().validateBookingMonth(YearMonth.parse(month))).withMessage(MESSAGE);
    }

    @Test
    void midnightChangesNewDecisionsWithoutChangingAnOperationAlreadyInProgress() {
        var clock = mock(Clock.class);
        when(clock.withZone(BUSINESS_ZONE)).thenReturn(clock);
        when(clock.getZone()).thenReturn(BUSINESS_ZONE);
        when(clock.instant()).thenReturn(Instant.parse("2026-12-31T22:59:59Z"), Instant.parse("2026-12-31T23:00:00Z"));
        var bookingPolicy = new AppointmentBookingPolicy(clock);

        var december = bookingPolicy.currentWindow();
        var january = bookingPolicy.currentWindow();

        assertThat(december.lastBookableDate()).isEqualTo("2027-12-31");
        assertThat(january.lastBookableDate()).isEqualTo("2028-12-31");
        assertThatExceptionOfType(InvalidAppointmentRequestException.class)
                .isThrownBy(() -> january.validateBookingDate(LocalDate.MAX))
                .withMessage("Rezerwacja jest możliwa maksymalnie do 31.12.2028.");
    }
}
