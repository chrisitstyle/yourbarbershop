package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.*;

class AppointmentCalendarServiceTest {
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
