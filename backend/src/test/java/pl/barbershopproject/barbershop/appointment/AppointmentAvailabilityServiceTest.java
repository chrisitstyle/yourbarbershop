package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.DayOfWeek;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.EnumMap;

import static java.time.DayOfWeek.MONDAY;
import static java.time.LocalTime.of;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppointmentAvailabilityServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AppointmentSlotStore slotStore = new AppointmentSlotStore(jdbc);
    private final PaymentRefundRepository refunds = mock(PaymentRefundRepository.class);
    private final SalonOpeningHoursService hours = new SalonOpeningHoursService(new SalonOpeningHoursProperties(
            Map.of(MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 0), of(20, 0)))));
    private final AppointmentBookingPolicy policy = new AppointmentBookingPolicy(
            Clock.fixed(Instant.parse("2026-12-21T09:00:00Z"), ZoneOffset.UTC));
    private final AppointmentTimeRules rules = new AppointmentTimeRules(hours);
    private final AppointmentAvailabilityService service = new AppointmentAvailabilityService(
            null, slotStore, refunds, rules, null, policy);
    private final Order order = Order.builder().idOrder(1L).orderStatus(OrderStatus.NOWE)
            .bookedOffer(BookedOffer.from(Offer.builder().kind("Cut").cost(BigDecimal.TEN)
                    .durationMinutes(35).bufferMinutes(10).build())).build();

    @Test
    void openingAtFivePastTheHourRoundsOnlyCustomerStartsUpToTheNextQuarter() {
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(Map.of(
                MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 5), of(9, 50)))));
        var offers = mock(OfferQuery.class);
        when(offers.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(35).bufferMinutes(10).build());
        var availability = new AppointmentAvailabilityService(mock(AppointmentSlotRepository.class), slotStore, refunds,
                new AppointmentTimeRules(schedule), offers,
                new AppointmentBookingPolicy(Clock.fixed(Instant.parse("2026-12-28T07:00:00Z"), ZoneOffset.UTC)));
        var monday = LocalDate.of(2026, 12, 28);

        var customer = availability.availability(1L, monday);
        var admin = availability.adminAvailability(1L, monday, false);

        assertThat(customer.slots()).extracting(AppointmentAvailability.Slot::time)
                .containsExactly("09:15", "09:30", "09:45");
        assertThat(customer.slots()).noneMatch(AppointmentAvailability.Slot::available);
        assertThat(admin.slots()).filteredOn(AppointmentAvailability.Slot::available)
                .containsExactly(new AppointmentAvailability.Slot("09:05", true));
    }

    @ParameterizedTest
    @CsvSource({"09:45, 10:00, AVAILABLE", "10:00, 09:30, LIMITED"})
    void threeAvailableStartsMayFitOnlyTwoIndependentVisits(
            LocalTime firstBusyUnit, String secondStart, MonthlyAppointmentAvailability.Status expectedStatus) {
        var monday = LocalDate.of(2026, 12, 28);
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            days.put(day, new SalonOpeningHoursProperties.DayHours(true, null, null));
        }
        days.put(MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 5), of(11, 15)));
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
        var repository = mock(AppointmentSlotRepository.class);
        when(repository.occupiedBetween(any(), any()))
                .thenReturn(List.of(monday.atTime(firstBusyUnit), monday.atTime(10, 30)));
        var offers = mock(OfferQuery.class);
        when(offers.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(20).bufferMinutes(10).build());
        var morning = Clock.fixed(Instant.parse("2026-12-28T07:00:00Z"), ZoneOffset.UTC);
        var availability = new AppointmentAvailabilityService(repository, slotStore, refunds,
                new AppointmentTimeRules(schedule), offers, new AppointmentBookingPolicy(morning));

        var daily = availability.availability(1L, monday);
        var monthly = availability.monthlyAvailability(1L, YearMonth.from(monday), true);

        // A 09:30 start overlaps the 09:15 visit. A 10:00 start fits between the other two visits.
        assertThat(daily.slots()).filteredOn(AppointmentAvailability.Slot::available)
                .extracting(AppointmentAvailability.Slot::time).containsExactly("09:15", secondStart, "10:45");
        assertThat(monthly.days()).contains(new MonthlyAppointmentAvailability.Day(monday, expectedStatus, 3));
        assertThat(monthly.nextAvailability().slot()).isEqualTo(new MonthlyAppointmentAvailability.Start(monday, "09:15"));
    }

    @ParameterizedTest
    @CsvSource({",", "15, 15"})
    void slotOwnerRequiresExactlyOneOrderKey(Long orderId, Long guestOrderId) {
        assertThatThrownBy(() -> new AppointmentSlotOwner(orderId, guestOrderId))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"order:15, REGISTERED, 15,", "guest-order:15, GUEST, ,15"})
    void movePreviewRespectsForeignUnitsEvenWhenOnlyTheBufferOverlaps(
            String calendarId, AppointmentCalendarDetailsResponse.CustomerType type, Long orderId, Long guestOrderId) {
        var monday = LocalDate.of(2026, 12, 28);
        var slots = mock(AppointmentSlotRepository.class);
        var availability = new AppointmentAvailabilityService(slots, slotStore, refunds, rules, null, policy);
        var visit = mock(AppointmentCalendarDetailsResponse.class);
        when(visit.id()).thenReturn(calendarId);
        when(visit.customerType()).thenReturn(type);
        when(visit.canReschedule()).thenReturn(true);
        when(visit.start()).thenReturn(monday.atTime(9, 15));
        when(visit.durationMinutes()).thenReturn(35);
        when(visit.bufferMinutes()).thenReturn(10);
        when(slots.occupiedStartsBetweenExcludingOwner(monday.atStartOfDay(), monday.plusDays(1).atStartOfDay(),
                orderId, guestOrderId)).thenReturn(List.of(monday.atTime(9, 45)));

        var preview = availability.moveAvailability(visit, monday, monday.plusDays(1), false);

        // 09:00 ends exactly at the foreign unit. At 09:05 only the buffer would overlap it.
        assertThat(preview.starts()).contains(monday.atTime(9, 0), monday.atTime(9, 50))
                .doesNotContain(monday.atTime(9, 5), monday.atTime(9, 45));
    }

    @Test
    void neitherGridCanClaimUnitsOutsideTheValidatedWindow() {
        order.setVisitDate(LocalDateTime.of(2028, 1, 1, 12, 0));
        var window = policy.currentWindow();
        assertThatThrownBy(() -> service.reserveSlot(order, window))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("31.12.2027");
        assertThatThrownBy(() -> service.reserveAdminSlot(order, window))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("31.12.2027");
        verifyNoInteractions(jdbc);
    }

    @Test
    void sqlBoundsStillApplyWhenTheBusinessYearWouldPermitTheLastMysqlMonth() {
        var offers = mock(OfferQuery.class);
        var slots = mock(AppointmentSlotRepository.class);
        when(offers.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(30).bufferMinutes(0).build());
        var farFuture = new AppointmentBookingPolicy(Clock.fixed(Instant.parse("9998-01-01T10:00:00Z"), ZoneOffset.UTC));
        var availability = new AppointmentAvailabilityService(slots, slotStore, refunds, rules, offers, farFuture);

        assertThatThrownBy(() -> availability.monthlyAvailability(1L, YearMonth.of(9999, 12)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(slots);
    }

    @Test
    void requiresStart() {
        assertThatThrownBy(() -> service.reserveSlot(order, policy.currentWindow())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Termin wizyty jest wymagany");
        verifyNoInteractions(jdbc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10:00", "09:45", "10:05", "10:30:01", "10:30:00.000001", "19:30", "23:45"})
    void rejectsElapsedOffGridOrOverrunningIntervals(String time) {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T" + time));
        assertThatThrownBy(() -> service.reserveSlot(order, policy.currentWindow())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void historicalStatusChangeAndCancelledEditsDoNotRevalidateOrTouchSlots() {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T09:00"));
        service.updateSlotReservation(order, order.getVisitDate(), OrderStatus.ZREALIZOWANE, false);
        order.setOrderStatus(OrderStatus.ANULOWANE);
        service.updateSlotReservation(order, order.getVisitDate(), OrderStatus.ANULOWANE, true);
        service.releaseIfReserved(order);
        verifyNoInteractions(jdbc);
    }

    @ParameterizedTest
    @CsvSource({"1062, PRIMARY", "1062, uq_appointment_slot_visit_date_other", "1061, uq_appointment_slot_visit_date"})
    void unrelatedUniqueViolationIsNotASlotConflict(int errorCode, String key) {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T19:15"));
        var failure = new DuplicateKeyException("Duplicate key", new SQLException(key, "23000", errorCode));
        doThrow(failure).when(jdbc).batchUpdate(anyString(), anyCollection(), eq(9), any());
        assertThatThrownBy(() -> service.reserveSlot(order, policy.currentWindow())).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28T09:00", "2026-12-21T19:15"})
    void acceptsOpeningAndEndingExactlyAtClosing(String start) {
        order.setVisitDate(LocalDateTime.parse(start));
        service.reserveSlot(order, policy.currentWindow());
        verify(jdbc).batchUpdate(anyString(), anyCollection(), eq(9), any());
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
        var repository = mock(AppointmentSlotRepository.class);
        var offers = mock(OfferQuery.class);
        when(offers.getRequiredOffer(1L)).thenReturn(Offer.builder().durationMinutes(35).bufferMinutes(10).build());
        var schedule = new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
        var availability = new AppointmentAvailabilityService(repository, slotStore, refunds,
                new AppointmentTimeRules(schedule), offers,
                new AppointmentBookingPolicy(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)));
        var today = LocalDate.parse(salonDate);
        var nearest = availability.monthlyAvailability(1L, YearMonth.from(today), true).nextAvailability();
        assertThat(nearest.searchedFrom()).isEqualTo(today);
        assertThat(nearest.searchedThrough()).isEqualTo(today.plusDays(89));
        assertThat(nearest.slot()).isEqualTo(new MonthlyAppointmentAvailability.Start(LocalDate.parse(expected), "09:00"));
        verify(repository).occupiedBetween(today.atStartOfDay(), today.plusDays(90).atStartOfDay());
        verify(offers).getRequiredOffer(1L);
    }

}
