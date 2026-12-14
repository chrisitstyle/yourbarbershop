package pl.barbershopproject.barbershop.order.deletion;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;

/**
 * Prepares registered and guest orders for deletion in the calling service's transaction.
 * The service remains responsible for deleting the entity and publishing the audit event.
 */
@Component
@RequiredArgsConstructor
public class OrderDeletionCoordinator {

    private final OrderModificationPolicy orderModificationPolicy;
    private final AppointmentReservation appointmentReservation;

    /**
     * Releases a reserved appointment only if {@link OrderModificationPolicy#validateDeletion}
     * permits deletion. Only cash or card payments on site with status {@code NIE_WYMAGANA}
     * qualify. The caller must lock the payment before the order in the current transaction.
     *
     * @param order locked order whose visit date and status determine the reservation
     * @param payment required payment belonging to the locked order
     * @throws OrderDeletionNotAllowedException if the payment method or status prevents deletion
     */
    public void prepareDeletion(OrderUpdateTarget order, Payment payment) {
        orderModificationPolicy.validateDeletion(payment);
        appointmentReservation.releaseIfReserved(order.getVisitDate(), order.getOrderStatus());
    }
}
