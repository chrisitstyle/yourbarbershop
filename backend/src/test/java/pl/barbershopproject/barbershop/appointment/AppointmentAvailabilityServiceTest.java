package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import static java.time.DayOfWeek.MONDAY;
import static java.time.LocalTime.of;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppointmentAvailabilityServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SalonOpeningHoursService hours = new SalonOpeningHoursService(new SalonOpeningHoursProperties(
            Map.of(MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 0), of(20, 0)))));
    private final AppointmentAvailabilityService service = new AppointmentAvailabilityService(null, jdbc, hours, null,
            Clock.fixed(Instant.parse("2026-12-21T09:00:00Z"), ZoneOffset.UTC));
    private final Order order = Order.builder().idOrder(1L).orderStatus(OrderStatus.NOWE)
            .bookedOffer(BookedOffer.from(Offer.builder().kind("Cut").cost(BigDecimal.TEN)
                    .durationMinutes(35).bufferMinutes(10).build())).build();

    @Test
    void requiresStart() {
        assertThatThrownBy(() -> service.reserveSlot(order)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Termin wizyty jest wymagany");
        verifyNoInteractions(jdbc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10:00", "09:45", "10:05", "10:30:01", "10:30:00.000001", "19:30", "23:45"})
    void rejectsElapsedOffGridOrOverrunningIntervals(String time) {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T" + time));
        assertThatThrownBy(() -> service.reserveSlot(order)).isInstanceOf(IllegalArgumentException.class);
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

    @Test
    void unrelatedUniqueViolationIsNotASlotConflict() {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T19:15"));
        var failure = new DuplicateKeyException("PK", new SQLException("PRIMARY", "23000", 1062));
        doThrow(failure).when(jdbc).batchUpdate(anyString(), anyCollection(), eq(9), any());
        assertThatThrownBy(() -> service.reserveSlot(order)).isSameAs(failure);
    }
    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28T09:00", "2026-12-21T19:15"})
    void acceptsOpeningAndEndingExactlyAtClosing(String start) {
        order.setVisitDate(LocalDateTime.parse(start));
        service.reserveSlot(order);
        verify(jdbc).batchUpdate(anyString(), anyCollection(), eq(9), any());
    }

}
