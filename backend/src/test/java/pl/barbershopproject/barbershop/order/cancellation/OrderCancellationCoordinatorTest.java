package pl.barbershopproject.barbershop.order.cancellation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.refund.RefundTransactionService;
import pl.barbershopproject.barbershop.payment.refund.RefundTransactionService.RefundReservation;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderCancellationCoordinatorTest {

    private static final LocalDateTime VISIT_DATE = LocalDateTime.of(2026, 6, 12, 10, 30);

    @Mock
    private OrderModificationPolicy orderModificationPolicy;
    @Mock
    private RefundTransactionService refundTransactionService;
    @Mock
    private AppointmentReservation appointmentReservation;
    @Mock
    private OrderUpdateTarget order;
    @Mock
    private Payment payment;
    @InjectMocks
    private OrderCancellationCoordinator coordinator;

    @Test
    void shouldReserveFullRefundBeforeReadingPreviousStatusAndReleasingAppointment() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        when(order.getVisitDate()).thenReturn(VISIT_DATE);
        when(payment.getIdPayment()).thenReturn(7L);
        when(orderModificationPolicy.requiresFullRefundForAdminCancellation(OrderStatus.NOWE, payment))
                .thenReturn(true);
        when(refundTransactionService.reserveFullRefund(7L))
                .thenReturn(new RefundReservation(15L, "pi_test", 8000L, "PLN", "refund-key"));

        OrderCancellationResult result = coordinator.prepareAdminCancellation(order, payment);

        assertEquals(15L, result.refundId());
        assertEquals(OrderStatus.NOWE, result.previousStatus());
        InOrder sequence = inOrder(order, orderModificationPolicy, refundTransactionService, appointmentReservation);
        sequence.verify(order).getOrderStatus();
        sequence.verify(orderModificationPolicy).requiresFullRefundForAdminCancellation(OrderStatus.NOWE, payment);
        sequence.verify(refundTransactionService).reserveFullRefund(7L);
        sequence.verify(order).getOrderStatus();
        sequence.verify(order).getVisitDate();
        sequence.verify(appointmentReservation).releaseIfReserved(VISIT_DATE, OrderStatus.NOWE);
    }

    @Test
    void shouldReleaseAppointmentAndReturnNullRefundIdWhenNoRefundIsRequired() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        when(order.getVisitDate()).thenReturn(VISIT_DATE);
        when(orderModificationPolicy.requiresFullRefundForAdminCancellation(OrderStatus.NOWE, payment))
                .thenReturn(false);

        OrderCancellationResult result = coordinator.prepareAdminCancellation(order, payment);

        assertNull(result.refundId());
        assertEquals(OrderStatus.NOWE, result.previousStatus());
        verifyNoInteractions(refundTransactionService);
        verify(appointmentReservation).releaseIfReserved(VISIT_DATE, OrderStatus.NOWE);
    }

    @Test
    void shouldKeepAppointmentAndSkipRefundWhenCancellationIsRejected() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.ANULOWANE);
        var rejection = new OrderStatusChangeNotAllowedException("Already cancelled");
        when(orderModificationPolicy.requiresFullRefundForAdminCancellation(OrderStatus.ANULOWANE, payment))
                .thenThrow(rejection);

        assertSame(rejection, assertThrows(OrderStatusChangeNotAllowedException.class,
                () -> coordinator.prepareAdminCancellation(order, payment)));

        verifyNoInteractions(refundTransactionService, appointmentReservation);
    }

    @Test
    void shouldPropagateRefundReservationFailureWithoutReleasingAppointment() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        when(payment.getIdPayment()).thenReturn(7L);
        when(orderModificationPolicy.requiresFullRefundForAdminCancellation(OrderStatus.NOWE, payment))
                .thenReturn(true);
        var failure = new RefundAlreadyExistsException();
        when(refundTransactionService.reserveFullRefund(7L)).thenThrow(failure);

        assertSame(failure, assertThrows(RefundAlreadyExistsException.class,
                () -> coordinator.prepareAdminCancellation(order, payment)));

        verify(order).getOrderStatus();
        verifyNoInteractions(appointmentReservation);
    }
}
