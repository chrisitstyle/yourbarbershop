package pl.barbershopproject.barbershop.order.update;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferChangeHandler;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Coordinates the common preparation steps required before updating an order-like entity.
 * It validates status transitions, resolves and applies offer changes, and updates
 * appointment slot reservations.
 */
@Component
@RequiredArgsConstructor
public class OrderUpdateCoordinator {

    private final OrderModificationPolicy orderModificationPolicy;
    private final OfferQuery offerQuery;
    private final OfferChangeHandler offerChangeHandler;
    private final AppointmentReservation appointmentReservation;

    /**
     * Prepares an order update by validating the requested status, applying an offer change
     * when needed, and updating the appointment slot reservation.
     *
     * @param order           order-like entity being updated
     * @param payment         payment associated with the order
     * @param targetOfferId   identifier of the requested offer
     * @param targetVisitDate requested visit date
     * @param requestedStatus requested order status, or {@code null} to keep the current status
     * @return current and target statuses required by the caller to complete the update
     */
    public OrderUpdateResult prepareUpdate(
            OrderUpdateTarget order,
            Payment payment,
            Long targetOfferId,
            LocalDateTime targetVisitDate,
            OrderStatus requestedStatus
    ) {
        OrderStatus currentStatus = order.getOrderStatus();

        OrderStatus targetStatus = requestedStatus != null
                ? requestedStatus
                : currentStatus;

        orderModificationPolicy.validateUpdate(
                currentStatus,
                targetStatus,
                payment
        );

        // A time-only edit retains the snapshot even if the catalog entry was removed.
        if (targetOfferId == null && order.getOffer() != null) {
            throw new IllegalArgumentException("Offer ID is required");
        }
        if (targetOfferId == null || (!targetVisitDate.equals(order.getVisitDate()) && order.getOffer() != null
                && targetOfferId.equals(order.getOffer().getIdOffer()))) {
            appointmentReservation.updateAdminSlots(order, targetVisitDate, targetStatus, false);
            return new OrderUpdateResult(currentStatus, targetStatus);
        }
        Offer targetOffer = offerQuery.getRequiredOffer(
                targetOfferId);

        var originalSnapshot = order.getBookedOffer();
        offerChangeHandler.updateIfChanged(
                order.getOffer(),
                targetOffer,
                payment,
                order::setOffer,
                order::setBookedOffer);

        appointmentReservation.updateAdminSlots(
                order, targetVisitDate, targetStatus, originalSnapshot != order.getBookedOffer());

        return new OrderUpdateResult(
                currentStatus,
                targetStatus);
    }
}
