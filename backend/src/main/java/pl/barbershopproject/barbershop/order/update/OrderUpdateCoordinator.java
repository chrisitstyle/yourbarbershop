package pl.barbershopproject.barbershop.order.update;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Coordinates status validation, offer selection and slot synchronization for both order types.
 */
@Component
@RequiredArgsConstructor
public class OrderUpdateCoordinator {

    private final OrderModificationPolicy orderModificationPolicy;
    private final OfferChangeHandler offerChangeHandler;
    private final AppointmentReservation appointmentReservation;

    /**
     * Runs within the caller's transaction after the payment and order have been locked.
     * Slot synchronization uses the result of the offer selection and the resulting booked terms.
     * The caller applies the date and status only after this method succeeds.
     *
     * @param order registered or guest order being updated
     * @param payment payment associated with the order
     * @param requestedOfferId requested offer ID, nullable for an order without a catalogue link
     * @param targetVisitDate requested visit date
     * @param requestedStatus requested order status, or {@code null} to keep the current status
     * @return current and target statuses required by the caller to complete the update
     * @throws InvalidOrderUpdateException if the offer ID is required but missing
     * @throws InvalidAppointmentRequestException if the start is invalid
     * @throws OfferNotFoundException if the replacement does not exist
     * @throws OrderOfferChangeNotAllowedException if payment rules prohibit a replacement
     * @throws AppointmentSlotTakenException if the resulting interval conflicts with another visit
     */
    public OrderUpdateResult prepareUpdate(
            OrderUpdateTarget order,
            Payment payment,
            Long requestedOfferId,
            LocalDateTime targetVisitDate,
            OrderStatus requestedStatus
    ) {
        OrderStatus currentStatus = order.getOrderStatus();
        OrderStatus targetStatus = requestedStatus != null ? requestedStatus : currentStatus;

        orderModificationPolicy.validateUpdate(currentStatus, targetStatus, payment);

        boolean offerChanged = offerChangeHandler.applyIfChanged(order, payment, requestedOfferId);
        appointmentReservation.updateAdminSlots(order, targetVisitDate, targetStatus, offerChanged);

        return new OrderUpdateResult(currentStatus, targetStatus);
    }
}
