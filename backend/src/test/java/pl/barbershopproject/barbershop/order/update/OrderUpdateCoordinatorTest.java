package pl.barbershopproject.barbershop.order.update;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Verifies the update sequence and the explicit change signal passed to slot synchronization. */
class OrderUpdateCoordinatorTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 10, 12, 0);

    private final OrderModificationPolicy policy = mock(OrderModificationPolicy.class);
    private final OfferChangeHandler offerChangeHandler = mock(OfferChangeHandler.class);
    private final AppointmentReservation reservation = mock(AppointmentReservation.class);
    private final OrderUpdateCoordinator coordinator = new OrderUpdateCoordinator(policy, offerChangeHandler, reservation);
    private final OrderUpdateTarget order = mock(OrderUpdateTarget.class);
    private final Payment payment = mock(Payment.class);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void forwardsTheSelectionResultEvenWhenTheSnapshotReferenceStaysTheSame(boolean offerChanged) {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        when(offerChangeHandler.applyIfChanged(order, payment, 2L)).thenReturn(offerChanged);

        OrderUpdateResult result = coordinator.prepareUpdate(order, payment, 2L, START, OrderStatus.ZREALIZOWANE);

        assertThat(result.currentStatus()).isEqualTo(OrderStatus.NOWE);
        assertThat(result.targetStatus()).isEqualTo(OrderStatus.ZREALIZOWANE);

        var sequence = inOrder(policy, offerChangeHandler, reservation);
        sequence.verify(policy).validateUpdate(OrderStatus.NOWE, OrderStatus.ZREALIZOWANE, payment);
        sequence.verify(offerChangeHandler).applyIfChanged(order, payment, 2L);
        sequence.verify(reservation).updateAdminSlots(order, START, OrderStatus.ZREALIZOWANE, offerChanged);
    }

    @Test
    void keepsCurrentStatusWhenNoStatusIsRequested() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);

        OrderUpdateResult result = coordinator.prepareUpdate(order, payment, 2L, START, null);

        assertThat(result.currentStatus()).isEqualTo(OrderStatus.NOWE);
        assertThat(result.targetStatus()).isEqualTo(OrderStatus.NOWE);
        verify(policy).validateUpdate(OrderStatus.NOWE, OrderStatus.NOWE, payment);
        verify(offerChangeHandler).applyIfChanged(order, payment, 2L);
        verify(reservation).updateAdminSlots(order, START, OrderStatus.NOWE, false);
    }

    @Test
    void rejectedStatusStopsOfferSelectionAndSlotSynchronization() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        var rejection = new OrderStatusChangeNotAllowedException(
                "Nie można zrealizować zamówienia przed rozliczeniem płatności");
        doThrow(rejection).when(policy).validateUpdate(OrderStatus.NOWE, OrderStatus.ZREALIZOWANE, payment);

        assertThatThrownBy(() -> coordinator.prepareUpdate(order, payment, 2L, START, OrderStatus.ZREALIZOWANE))
                .isSameAs(rejection)
                .hasMessage("Nie można zrealizować zamówienia przed rozliczeniem płatności");

        verify(policy).validateUpdate(OrderStatus.NOWE, OrderStatus.ZREALIZOWANE, payment);
        verifyNoInteractions(offerChangeHandler, reservation);
    }

    @Test
    void missingOfferStopsSlotSynchronization() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        when(offerChangeHandler.applyIfChanged(order, payment, 2L)).thenThrow(new OfferNotFoundException(2L));

        assertThatThrownBy(() -> coordinator.prepareUpdate(order, payment, 2L, START, OrderStatus.NOWE))
                .isInstanceOf(OfferNotFoundException.class)
                .hasMessage("Oferta o ID: 2 nie istnieje");

        verify(policy).validateUpdate(OrderStatus.NOWE, OrderStatus.NOWE, payment);
        verify(offerChangeHandler).applyIfChanged(order, payment, 2L);
        verifyNoInteractions(reservation);
    }

    @Test
    void rejectedOfferChangeStopsSlotSynchronization() {
        when(order.getOrderStatus()).thenReturn(OrderStatus.NOWE);
        var rejection = new OrderOfferChangeNotAllowedException("Nie można zmienić oferty w opłaconym zamówieniu");
        when(offerChangeHandler.applyIfChanged(order, payment, 2L)).thenThrow(rejection);

        assertThatThrownBy(() -> coordinator.prepareUpdate(order, payment, 2L, START, OrderStatus.NOWE))
                .isSameAs(rejection)
                .hasMessage("Nie można zmienić oferty w opłaconym zamówieniu");

        verify(offerChangeHandler).applyIfChanged(order, payment, 2L);
        verifyNoInteractions(reservation);
    }
}
