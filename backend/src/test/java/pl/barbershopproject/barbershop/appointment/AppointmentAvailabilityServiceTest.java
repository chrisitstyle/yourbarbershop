package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentSlotResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentStartResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.Day;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse.Status;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static java.time.DayOfWeek.MONDAY;
import static java.time.LocalTime.of;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Verifies preview grids, capacity and search boundaries independently of reservation writes. */
class AppointmentAvailabilityServiceTest {
    private final SalonOpeningHoursService openingHoursService = new SalonOpeningHoursService(
            new SalonOpeningHoursProperties(Map.of(
                    MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 0), of(20, 0)))));
    private final AppointmentBookingPolicy appointmentBookingPolicy = new AppointmentBookingPolicy(
            Clock.fixed(Instant.parse("2026-12-21T09:00:00Z"), ZoneOffset.UTC));
    private final AppointmentTimeRules appointmentTimeRules = new AppointmentTimeRules(openingHoursService);

    @Test
    void openingAtFivePastTheHourRoundsOnlyCustomerStartsUpToTheNextQuarter() {
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(Map.of(
                MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 5), of(9, 50)))));
        var offerQuery = mock(OfferQuery.class);
        when(offerQuery.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(35).bufferMinutes(10).build());
        var availability = new AppointmentAvailabilityService(mock(AppointmentSlotRepository.class),
                new AppointmentTimeRules(schedule), offerQuery,
                new AppointmentBookingPolicy(Clock.fixed(Instant.parse("2026-12-28T07:00:00Z"), ZoneOffset.UTC)));
        var monday = LocalDate.of(2026, 12, 28);

        var customer = availability.availability(1L, monday);
        var admin = availability.adminAvailability(1L, monday, false);

        assertThat(customer.slots()).extracting(AppointmentSlotResponse::time)
                .containsExactly("09:15", "09:30", "09:45");
        assertThat(customer.slots()).noneMatch(AppointmentSlotResponse::available);
        assertThat(admin.slots()).filteredOn(AppointmentSlotResponse::available)
                .containsExactly(new AppointmentSlotResponse("09:05", true));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 89, 90, 91})
    void adminSearchIncludesTheDisplayedDayAndStopsAfterNinetyDays(int firstFreeDay) {
        var firstDate = LocalDate.of(2026, 12, 28);
        LocalDate firstFreeDate = firstDate.plusDays(firstFreeDay - 1L);
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (DayOfWeek weekday : DayOfWeek.values()) {
            days.put(weekday, new SalonOpeningHoursProperties.DayHours(false, of(9, 5), of(9, 10)));
        }

        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
        var slotRepository = mock(AppointmentSlotRepository.class);
        var offerQuery = mock(OfferQuery.class);
        when(offerQuery.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(5).bufferMinutes(0).build());
        when(slotRepository.occupiedStartsBetween(any(), any()))
                .thenReturn(firstDate.datesUntil(firstFreeDate).map(date -> date.atTime(9, 5)).toList());

        var availability = new AppointmentAvailabilityService(
                slotRepository, new AppointmentTimeRules(schedule), offerQuery, appointmentBookingPolicy);

        var preview = availability.adminAvailability(1L, firstDate, true);

        assertThat(preview.slots()).containsExactly(new AppointmentSlotResponse("09:05", firstFreeDay == 1));
        assertThat(preview.nearest()).isEqualTo(firstFreeDay <= 90
                ? new AppointmentStartResponse(firstFreeDate, "09:05") : null);
        verify(slotRepository).occupiedStartsBetween(firstDate.atStartOfDay(), firstDate.plusDays(90).atStartOfDay());
    }

    @ParameterizedTest
    @CsvSource({"09:45, 10:00, AVAILABLE", "10:00, 09:30, LIMITED"})
    void threeAvailableStartsMayFitOnlyTwoIndependentVisits(
            LocalTime firstBusyUnit, String secondStart, Status expectedStatus) {
        var monday = LocalDate.of(2026, 12, 28);
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            days.put(day, new SalonOpeningHoursProperties.DayHours(true, null, null));
        }
        days.put(MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 5), of(11, 15)));
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
        var slotRepository = mock(AppointmentSlotRepository.class);
        when(slotRepository.occupiedStartsBetween(any(), any()))
                .thenReturn(List.of(monday.atTime(firstBusyUnit), monday.atTime(10, 30)));
        var offerQuery = mock(OfferQuery.class);
        when(offerQuery.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(20).bufferMinutes(10).build());
        var morning = Clock.fixed(Instant.parse("2026-12-28T07:00:00Z"), ZoneOffset.UTC);
        var availability = new AppointmentAvailabilityService(slotRepository,
                new AppointmentTimeRules(schedule), offerQuery, new AppointmentBookingPolicy(morning));

        var daily = availability.availability(1L, monday);
        var monthly = availability.monthlyAvailability(1L, YearMonth.from(monday), true);

        // A 09:30 start overlaps the 09:15 visit. A 10:00 start fits between the other two visits.
        assertThat(daily.slots()).filteredOn(AppointmentSlotResponse::available)
                .extracting(AppointmentSlotResponse::time).containsExactly("09:15", secondStart, "10:45");
        assertThat(monthly.days()).contains(new Day(monday, expectedStatus, 3));
        assertThat(monthly.nextAvailability().slot()).isEqualTo(new AppointmentStartResponse(monday, "09:15"));
    }

    @ParameterizedTest
    @CsvSource({"15,", ",15"})
    void movePreviewRespectsForeignUnitsEvenWhenOnlyTheBufferOverlaps(
            Long orderId, Long guestOrderId) {
        var monday = LocalDate.of(2026, 12, 28);
        var slotRepository = mock(AppointmentSlotRepository.class);
        var availability = new AppointmentAvailabilityService(
                slotRepository, appointmentTimeRules, null, appointmentBookingPolicy);
        var owner = new AppointmentSlotOwner(orderId, guestOrderId);
        var context = new AppointmentReschedulingContext(owner, monday.atTime(9, 15), 35, 10, 7L,
                appointmentBookingPolicy.currentWindow().now());
        when(slotRepository.occupiedStartsBetweenExcludingOwner(monday.atStartOfDay(), monday.plusDays(1).atStartOfDay(),
                orderId, guestOrderId)).thenReturn(List.of(monday.atTime(9, 45)));

        var preview = availability.moveAvailability(context, monday, monday.plusDays(1), false);

        // 09:00 ends exactly at the foreign unit. At 09:05 only the buffer would overlap it.
        assertThat(preview.version()).isEqualTo(context.version());
        assertThat(preview.starts()).doesNotContain(context.currentStart());
        assertThat(preview.starts()).contains(monday.atTime(9, 0), monday.atTime(9, 50))
                .doesNotContain(monday.atTime(9, 5), monday.atTime(9, 45));
    }

    @Test
    void movePreviewUsesTheEligibilityTimeEvenIfTheSalonYearHasSinceChanged() {
        var referenceTime = LocalDate.of(2026, 12, 31).atTime(23, 59);
        var context = new AppointmentReschedulingContext(new AppointmentSlotOwner(15L, null),
                referenceTime.plusDays(5), 35, 10, 7L, referenceTime);
        var nextYear = new AppointmentBookingPolicy(Clock.fixed(Instant.parse("2026-12-31T23:00:00Z"), ZoneOffset.UTC));
        var slotRepository = mock(AppointmentSlotRepository.class);
        var availability = new AppointmentAvailabilityService(slotRepository, appointmentTimeRules, null, nextYear);
        var outsideHorizon = LocalDate.of(2028, 1, 1);

        assertThatThrownBy(() -> availability.moveAvailability(
                context, outsideHorizon, outsideHorizon.plusDays(1), false))
                .isInstanceOf(InvalidAppointmentRequestException.class).hasMessageContaining("31.12.2027");
        verifyNoInteractions(slotRepository);
    }

    @Test
    void sqlBoundsStillApplyWhenTheBusinessYearWouldPermitTheLastMysqlMonth() {
        var offerQuery = mock(OfferQuery.class);
        var slotRepository = mock(AppointmentSlotRepository.class);
        when(offerQuery.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(30).bufferMinutes(0).build());
        var farFuture = new AppointmentBookingPolicy(Clock.fixed(Instant.parse("9998-01-01T10:00:00Z"), ZoneOffset.UTC));
        var availability = new AppointmentAvailabilityService(
                slotRepository, appointmentTimeRules, offerQuery, farFuture);

        assertThatThrownBy(() -> availability.monthlyAvailability(1L, YearMonth.of(9999, 12)))
                .isInstanceOf(InvalidAppointmentRequestException.class);
        verifyNoInteractions(slotRepository);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-03-29T00:30:00Z, 2026-03-29, 2026-03-30",
            "2026-10-25T01:30:00Z, 2026-10-25, 2026-10-26",
            "2028-02-28T19:00:00Z, 2028-02-28, 2028-02-29",
            "2026-12-31T19:00:00Z, 2026-12-31, 2027-01-01",
            "2026-12-31T23:15:00Z, 2027-01-01, 2027-01-01"
    })
    void nearestUsesWarsawCalendarAtClockAndYearBoundaries(String instant, String salonDate, String expected) {
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (var day : DayOfWeek.values()) {
            days.put(day, new SalonOpeningHoursProperties.DayHours(day == DayOfWeek.SUNDAY, of(9, 0), of(20, 0)));
        }
        var slotRepository = mock(AppointmentSlotRepository.class);
        var offerQuery = mock(OfferQuery.class);
        when(offerQuery.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(35).bufferMinutes(10).build());
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
        var availability = new AppointmentAvailabilityService(slotRepository,
                new AppointmentTimeRules(schedule), offerQuery,
                new AppointmentBookingPolicy(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)));
        var today = LocalDate.parse(salonDate);
        var nextAvailability = availability.monthlyAvailability(1L, YearMonth.from(today), true).nextAvailability();
        assertThat(nextAvailability.searchedFrom()).isEqualTo(today);
        assertThat(nextAvailability.searchedThrough()).isEqualTo(today.plusDays(89));
        assertThat(nextAvailability.slot())
                .isEqualTo(new AppointmentStartResponse(LocalDate.parse(expected), "09:00"));
        verify(slotRepository).occupiedStartsBetween(today.atStartOfDay(), today.plusDays(90).atStartOfDay());
        verify(offerQuery).getRequiredOffer(1L);
    }
}
