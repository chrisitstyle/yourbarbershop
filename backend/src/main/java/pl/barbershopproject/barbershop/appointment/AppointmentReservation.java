package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/** Changes ownership of five-minute units inside the caller's order transaction. */
public interface AppointmentReservation {

    /** The order must already have its generated ID and immutable service snapshot. */
    void reserveSlot(OrderUpdateTarget order);

    void reserveAdminSlot(OrderUpdateTarget order);

    /** The order retains its original date and status but already carries the target snapshot. */
    void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                               OrderStatus targetStatus, boolean offerChanged);

    void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                          OrderStatus targetStatus, boolean offerChanged);

    /** Releases only this order's units, including its technical buffer. */
    void releaseIfReserved(OrderUpdateTarget order);
}
