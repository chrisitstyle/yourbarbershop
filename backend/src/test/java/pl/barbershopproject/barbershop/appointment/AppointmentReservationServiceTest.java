package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static java.time.DayOfWeek.MONDAY;
import static java.time.LocalTime.of;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Checks both reservation grids, status transitions and propagation of unrelated database failures. */
class AppointmentReservationServiceTest {
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final AppointmentSlotStore appointmentSlotStore = new AppointmentSlotStore(jdbcTemplate);
    private final PaymentRefundRepository paymentRefundRepository = mock(PaymentRefundRepository.class);
    private final SalonOpeningHoursService openingHoursService = new SalonOpeningHoursService(
            new SalonOpeningHoursProperties(Map.of(
                    MONDAY, new SalonOpeningHoursProperties.DayHours(false, of(9, 0), of(20, 0)))));
    private final AppointmentBookingPolicy appointmentBookingPolicy = new AppointmentBookingPolicy(
            Clock.fixed(Instant.parse("2026-12-21T09:00:00Z"), ZoneOffset.UTC));
    private final AppointmentTimeRules appointmentTimeRules = new AppointmentTimeRules(openingHoursService);
    private final AppointmentReservationService service = new AppointmentReservationService(
            appointmentSlotStore, paymentRefundRepository, appointmentTimeRules, appointmentBookingPolicy);
    private final Order order = Order.builder().idOrder(1L).orderStatus(OrderStatus.NOWE)
            .bookedOffer(BookedOffer.from(Offer.builder().kind("Cut").cost(BigDecimal.TEN)
                    .durationMinutes(35).bufferMinutes(10).build())).build();

    @ParameterizedTest
    @CsvSource({",", "15, 15"})
    void slotOwnerRequiresExactlyOneOrderKey(Long orderId, Long guestOrderId) {
        assertThatThrownBy(() -> new AppointmentSlotOwner(orderId, guestOrderId))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neitherGridCanClaimUnitsOutsideTheValidatedWindow() {
        order.setVisitDate(LocalDateTime.of(2028, 1, 1, 12, 0));
        AppointmentBookingPolicy.BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        assertThatThrownBy(() -> service.reserveSlot(order, bookingWindow))
                .isInstanceOf(InvalidAppointmentRequestException.class).hasMessageContaining("31.12.2027");
        assertThatThrownBy(() -> service.reserveAdminSlot(order, bookingWindow))
                .isInstanceOf(InvalidAppointmentRequestException.class).hasMessageContaining("31.12.2027");
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void adminCanReserveAGuestAtFivePastTheHourIncludingTheBuffer() {
        var mockSlotStore = mock(AppointmentSlotStore.class);
        var reservations = new AppointmentReservationService(
                mockSlotStore, paymentRefundRepository, appointmentTimeRules, appointmentBookingPolicy);
        var start = LocalDateTime.of(2026, 12, 28, 9, 5);
        var bookedOffer = BookedOffer.from(Offer.builder().kind("Trim").cost(BigDecimal.TEN)
                .durationMinutes(10).bufferMinutes(5).build());
        var guest = GuestOrder.builder().idGuestOrder(1L).visitDate(start).bookedOffer(bookedOffer).build();
        AppointmentBookingPolicy.BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();

        assertThatThrownBy(() -> reservations.reserveSlot(guest, bookingWindow))
                .isInstanceOf(InvalidAppointmentRequestException.class);
        verifyNoInteractions(mockSlotStore);
        reservations.reserveAdminSlot(guest, bookingWindow);

        verify(mockSlotStore).insert(new AppointmentSlotOwner(null, 1L),
                List.of(start, start.plusMinutes(5), start.plusMinutes(10)));
    }

    @Test
    void statusOnlyAdminEditSkipsRefundLookupAndRetainsHistoricalSlots() {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T09:00"));
        service.updateAdminSlots(order, order.getVisitDate(), OrderStatus.ZREALIZOWANE, false);
        verifyNoInteractions(paymentRefundRepository, jdbcTemplate);
    }

    @Test
    void conflictOnAnAddedUnitReportsTheRequestedStartOfTheMove() {
        var mockSlotStore = mock(AppointmentSlotStore.class);
        var reservations = new AppointmentReservationService(
                mockSlotStore, paymentRefundRepository, appointmentTimeRules, appointmentBookingPolicy);
        order.setVisitDate(LocalDateTime.parse("2026-12-28T09:00"));
        order.setPayment(Payment.builder()
                .idPayment(1L)
                .paymentMethod(PaymentMethod.GOTOWKA)
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .build());

        LocalDateTime targetStart = order.getVisitDate().plusMinutes(15);
        doThrow(mock(AppointmentSlotStore.UnitConflict.class)).when(mockSlotStore).replace(any(), anyList());

        assertThatThrownBy(() -> reservations.updateAdminSlots(order, targetStart, OrderStatus.NOWE, false))
                .isInstanceOf(AppointmentSlotTakenException.class).hasMessage("Termin " + targetStart + " jest już zajęty");
    }

    @Test
    void requiresStart() {
        assertThatThrownBy(() -> service.reserveSlot(order, appointmentBookingPolicy.currentWindow()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Termin wizyty jest wymagany");
        verifyNoInteractions(jdbcTemplate);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10:00", "09:45", "10:05", "10:30:01", "10:30:00.000001", "19:30", "23:45"})
    void rejectsElapsedOffGridOrOverrunningIntervals(String time) {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T" + time));
        assertThatThrownBy(() -> service.reserveSlot(order, appointmentBookingPolicy.currentWindow()))
                .isInstanceOf(InvalidAppointmentRequestException.class);
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void alreadyCancelledOrderSkipsValidationAndReleaseEvenAfterAServiceChange() {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T09:00"));
        order.setOrderStatus(OrderStatus.ANULOWANE);

        service.updateAdminSlots(order, order.getVisitDate(), OrderStatus.ANULOWANE, true);
        service.releaseIfReserved(order);

        verifyNoInteractions(paymentRefundRepository, jdbcTemplate);
    }

    @ParameterizedTest
    @CsvSource({"1062, PRIMARY", "1062, uq_appointment_slot_visit_date_other", "1061, uq_appointment_slot_visit_date"})
    void unrelatedUniqueViolationIsNotASlotConflict(int errorCode, String key) {
        order.setVisitDate(LocalDateTime.parse("2026-12-21T19:15"));
        var failure = new DuplicateKeyException("Duplicate key", new SQLException(key, "23000", errorCode));
        doThrow(failure).when(jdbcTemplate).batchUpdate(anyString(), anyCollection(), eq(9), any());
        assertThatThrownBy(() -> service.reserveSlot(order, appointmentBookingPolicy.currentWindow())).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28T09:00", "2026-12-21T19:15"})
    void acceptsOpeningAndEndingExactlyAtClosing(String start) {
        order.setVisitDate(LocalDateTime.parse(start));
        service.reserveSlot(order, appointmentBookingPolicy.currentWindow());
        verify(jdbcTemplate).batchUpdate(anyString(), anyCollection(), eq(9), any());
    }
}
