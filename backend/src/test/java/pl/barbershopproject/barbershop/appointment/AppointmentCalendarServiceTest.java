package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AppointmentCalendarServiceTest {
    @ParameterizedTest
    @CsvSource({"order, REGISTERED, 15,", "guest-order, GUEST, ,15"})
    void moveContextUsesTheVerifiedOwnerAndOriginalService(
            String type, AppointmentCalendarDetailsResponse.CustomerType customerType, Long orderId, Long guestOrderId) {
        var query = mock(AppointmentCalendarQuery.class);
        var calendar = new AppointmentCalendarService(query, mock(SalonOpeningHoursService.class));
        var visit = mock(AppointmentCalendarDetailsResponse.class);
        var start = LocalDate.of(2026, 12, 28).atTime(9, 15);
        when(query.details(type, 15L)).thenReturn(Optional.of(visit));
        when(visit.id()).thenReturn(type + ":15");
        when(visit.customerType()).thenReturn(customerType);
        when(visit.canReschedule()).thenReturn(true);
        when(visit.start()).thenReturn(start);
        when(visit.durationMinutes()).thenReturn(35);
        when(visit.bufferMinutes()).thenReturn(10);
        when(visit.version()).thenReturn(7L);

        AppointmentReschedulingContext context = calendar.reschedulingContext(type, 15L);

        assertThat(context).isEqualTo(new AppointmentReschedulingContext(
                new AppointmentSlotOwner(orderId, guestOrderId), start, 35, 10, 7L));
    }

    @Test
    void moveContextPreservesTheCalendarRestriction() {
        var query = mock(AppointmentCalendarQuery.class);
        var calendar = new AppointmentCalendarService(query, mock(SalonOpeningHoursService.class));
        var visit = mock(AppointmentCalendarDetailsResponse.class);
        when(query.details("order", 15L)).thenReturn(Optional.of(visit));
        when(visit.canReschedule()).thenReturn(false);
        when(visit.restriction()).thenReturn("PAYMENT_NOT_ELIGIBLE");

        assertThatThrownBy(() -> calendar.reschedulingContext("order", 15L))
                .isInstanceOf(ReschedulingPolicy.Conflict.class).hasMessage("PAYMENT_NOT_ELIGIBLE");
    }

    @Test
    void includesTheWholeConfiguredScheduleForASingleClosedDay() {
        var days = new EnumMap<DayOfWeek, SalonOpeningHoursProperties.DayHours>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            days.put(day, new SalonOpeningHoursProperties.DayHours(true, null, null));
        }
        days.put(DayOfWeek.MONDAY,
                new SalonOpeningHoursProperties.DayHours(false, LocalTime.of(8, 15), LocalTime.of(16, 45)));
        var query = mock(AppointmentCalendarQuery.class);
        var service = new AppointmentCalendarService(query,
                new SalonOpeningHoursService(new SalonOpeningHoursProperties(days)));
        LocalDate from = LocalDate.of(2026, 12, 27);
        LocalDate to = from.plusDays(1);
        when(query.findOverlapping(from.atStartOfDay(), to.atStartOfDay())).thenReturn(List.of());

        var result = service.read(from, to);

        assertThat(result.openingHours()).hasSize(7);
        assertThat(result.openingHours().get(DayOfWeek.MONDAY).open()).isEqualTo(LocalTime.of(8, 15));
        assertThat(result.openingHours().get(DayOfWeek.SUNDAY).closed()).isTrue();
        assertThat(result.appointments()).isEmpty();
        verify(query).findOverlapping(from.atStartOfDay(), to.atStartOfDay());
        verifyNoMoreInteractions(query);
    }

    @Test
    void rejectsExpiredBoundsOutsideTheDatabaseDateRangeBeforeQuerying() {
        var query = mock(AppointmentCalendarQuery.class);
        var service = new AppointmentCalendarService(query, mock(SalonOpeningHoursService.class));

        assertThatIllegalArgumentException().isThrownBy(() ->
                service.read(LocalDate.of(999, 12, 31), LocalDate.of(1000, 1, 1)));
        assertThatIllegalArgumentException().isThrownBy(() ->
                service.read(LocalDate.of(9999, 12, 31), LocalDate.of(10000, 1, 1)));
        verifyNoInteractions(query);
    }
}
