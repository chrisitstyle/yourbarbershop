package pl.barbershopproject.barbershop.order.deletion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderDeletionCoordinatorTest {

    private static final LocalDateTime VISIT_DATE = LocalDateTime.of(2030, 5, 6, 10, 0);

    @Mock
    private OrderModificationPolicy policy;
    @Mock
    private AppointmentReservation reservation;
    @Mock
    private OrderUpdateTarget order;
    @Mock
    private Payment payment;
    @InjectMocks
    private OrderDeletionCoordinator coordinator;

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void shouldValidatePaymentBeforeReleasingAppointmentForCurrentStatus(OrderStatus status) {
        when(order.getVisitDate()).thenReturn(VISIT_DATE);
        when(order.getOrderStatus()).thenReturn(status);

        coordinator.prepareDeletion(order, payment);

        InOrder sequence = inOrder(policy, reservation);
        sequence.verify(policy).validateDeletion(payment);
        sequence.verify(reservation).releaseIfReserved(VISIT_DATE, status);
    }

    @Test
    void shouldPropagateDeletionRejectionWithoutReleasingAppointment() {
        var rejection = new OrderDeletionNotAllowedException();
        doThrow(rejection).when(policy).validateDeletion(payment);

        assertSame(rejection, assertThrows(OrderDeletionNotAllowedException.class,
                () -> coordinator.prepareDeletion(order, payment)));
        verifyNoInteractions(reservation);
    }

    @Test
    void shouldPropagateAppointmentReleaseFailure() {
        when(order.getVisitDate()).thenReturn(VISIT_DATE);
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        var failure = new IllegalStateException("Appointment release failed");
        doThrow(failure).when(reservation).releaseIfReserved(VISIT_DATE, OrderStatus.NOWE);

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> coordinator.prepareDeletion(order, payment)));
    }
}
