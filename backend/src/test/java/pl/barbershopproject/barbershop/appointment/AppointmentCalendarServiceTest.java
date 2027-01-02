package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarReadRepository.DetailsRow;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarReadRepository.VisitRow;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchRequest;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarVisitResponse;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Checks calendar presentation and move eligibility against the same immutable visit data. */
class AppointmentCalendarServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T08:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime START = LocalDate.of(2026, 12, 28).atTime(9, 15);
    private final AppointmentCalendarReadRepository repository = mock(AppointmentCalendarReadRepository.class);
    private final AppointmentCalendarService calendar = new AppointmentCalendarService(
            repository, mock(SalonOpeningHoursService.class), CLOCK);

    @ParameterizedTest
    @CsvSource({"order, REGISTERED, 15,", "guest-order, GUEST, ,15"})
    void moveContextUsesTheVerifiedOwnerAndOriginalService(
            String type, AppointmentCalendarDetailsResponse.CustomerType customerType, Long orderId, Long guestOrderId) {
        var owner = new AppointmentSlotOwner(orderId, guestOrderId);
        VisitRow visit = visit(type + ":15", "Jan", "Kowal", false);
        when(repository.findDetails(type, 15L)).thenReturn(Optional.of(
                new DetailsRow(visit, owner, null, null, BigDecimal.TEN)));

        var details = calendar.getAppointmentDetails(type, 15L);
        AppointmentReschedulingContext context = calendar.getReschedulingContext(type, 15L);

        assertThat(details.customerType()).isEqualTo(customerType);
        assertThat(details.canReschedule()).isTrue();
        assertThat(details.restriction()).isNull();
        assertThat(context).isEqualTo(new AppointmentReschedulingContext(
                owner, START, 35, 10, 7L, START.toLocalDate().atTime(9, 0)));
    }

    @Test
    void moveContextPreservesTheCalendarRestriction() {
        VisitRow refunded = visit("order:15", "Jan", "Kowal", true);
        when(repository.findDetails("order", 15L)).thenReturn(Optional.of(
                new DetailsRow(refunded, new AppointmentSlotOwner(15L, null), null, null, BigDecimal.TEN)));

        var details = calendar.getAppointmentDetails("order", 15L);
        assertThat(details.canReschedule()).isFalse();
        assertThat(details.restriction()).isEqualTo("PAYMENT_NOT_ELIGIBLE");
        assertThatThrownBy(() -> calendar.getReschedulingContext("order", 15L))
                .isInstanceOf(ReschedulingPolicy.Conflict.class).hasMessage("PAYMENT_NOT_ELIGIBLE");
    }

    @Test
    void visitsStartingTogetherUseOneReferenceTimeEvenWhenTheClockReachesTheirStart() {
        var clock = mock(Clock.class);
        when(clock.withZone(BUSINESS_ZONE)).thenReturn(clock);
        when(clock.getZone()).thenReturn(BUSINESS_ZONE);
        Instant startInstant = START.atZone(BUSINESS_ZONE).toInstant();
        when(clock.instant()).thenReturn(startInstant.minusNanos(1), startInstant);
        var service = new AppointmentCalendarService(repository, weeklySchedule(), clock);
        LocalDate from = START.toLocalDate();
        LocalDate to = from.plusDays(1);
        when(repository.findOverlapping(from.atStartOfDay(), to.atStartOfDay())).thenReturn(List.of(
                visit("guest-order:15", "  Ewa ", "  𐐀abc ", false), visit("order:15", "Jan", " ", false)));

        var beforeStart = service.getCalendar(from, to).appointments();
        var atStart = service.getCalendar(from, to).appointments();

        assertThat(beforeStart).extracting(AppointmentCalendarVisitResponse::customerDisplayName)
                .containsExactly("Ewa 𐐀.", "Jan");
        assertThat(beforeStart).extracting(AppointmentCalendarVisitResponse::canReschedule).containsExactly(true, true);
        assertThat(atStart).extracting(AppointmentCalendarVisitResponse::canReschedule).containsExactly(false, false);
    }

    private static VisitRow visit(String id, String firstName, String lastName, boolean hasRefund) {
        return new VisitRow(id, firstName, lastName, "Cut", START, 35, 10, OrderStatus.NOWE, 7L,
                PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA, hasRefund);
    }

    private static SalonOpeningHoursService weeklySchedule() {
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            days.put(day, new SalonOpeningHoursProperties.DayHours(true, null, null));
        }
        days.put(DayOfWeek.MONDAY,
                new SalonOpeningHoursProperties.DayHours(false, LocalTime.of(8, 15), LocalTime.of(16, 45)));
        return new SalonOpeningHoursService(new SalonOpeningHoursProperties(days));
    }

    @ParameterizedTest
    @CsvSource({",false,,,", "true,true,ANULOWANE,MISSING,GOTOWKA", "false,false,NOWE,OPLACONA,MISSING"})
    void searchSeparatesTheSharedRangeFromVisitFilters(
            Boolean includeCancelled, boolean expectedInclusion, OrderStatus status,
            String paymentStatus, String paymentMethod) {
        var service = new AppointmentCalendarService(repository, weeklySchedule(), CLOCK);
        LocalDate from = START.toLocalDate();
        LocalDate to = from.plusDays(2);
        var request = new AppointmentCalendarSearchRequest(
                from, to, "Łukasz", includeCancelled, status, paymentStatus, paymentMethod, "Cut");

        service.searchAppointments(request);

        var expectedCriteria = new AppointmentCalendarSearchCriteria(
                "Łukasz", expectedInclusion, status, paymentStatus, paymentMethod, "Cut");
        verify(repository).findOverlapping(from.atStartOfDay(), to.atStartOfDay(), expectedCriteria);
        verify(repository).findServiceNames(from.atStartOfDay(), to.atStartOfDay(), expectedInclusion);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsContradictoryFiltersBeforeReadingVisitsOrServiceNames() {
        LocalDate from = START.toLocalDate();
        var request = new AppointmentCalendarSearchRequest(
                from, from.plusDays(1), null, false, OrderStatus.ANULOWANE, null, null, null);

        assertThatExceptionOfType(InvalidAppointmentRequestException.class)
                .isThrownBy(() -> calendar.searchAppointments(request))
                .withMessage("Invalid calendar filters");
        verifyNoInteractions(repository);
    }

    @Test
    void includesTheWholeConfiguredScheduleForASingleClosedDay() {
        var service = new AppointmentCalendarService(repository, weeklySchedule(), CLOCK);
        LocalDate from = LocalDate.of(2026, 12, 27);
        LocalDate to = from.plusDays(1);
        when(repository.findOverlapping(from.atStartOfDay(), to.atStartOfDay())).thenReturn(List.of());

        var result = service.getCalendar(from, to);

        assertThat(result.openingHours()).hasSize(7);
        assertThat(result.openingHours().get(DayOfWeek.MONDAY).open()).isEqualTo(LocalTime.of(8, 15));
        assertThat(result.openingHours().get(DayOfWeek.SUNDAY).closed()).isTrue();
        assertThat(result.appointments()).isEmpty();
        verify(repository).findOverlapping(from.atStartOfDay(), to.atStartOfDay());
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsExpiredBoundsOutsideTheDatabaseDateRangeBeforeQuerying() {
        assertThatExceptionOfType(InvalidAppointmentRequestException.class).isThrownBy(() ->
                calendar.getCalendar(LocalDate.of(999, 12, 31), LocalDate.of(1000, 1, 1)));
        assertThatExceptionOfType(InvalidAppointmentRequestException.class).isThrownBy(() ->
                calendar.getCalendar(LocalDate.of(9999, 12, 31), LocalDate.of(10000, 1, 1)));
        verifyNoInteractions(repository);
    }
}
