package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/** Changes ownership of five-minute units inside the caller's order transaction. */
public interface AppointmentReservation {

    /**
     * Claims the public start and buffer in the transaction that created the order.
     * @param order persisted order with a service snapshot
     * @param bookingWindow same salon time and horizon used to validate the date before the insert
     * @throws IllegalArgumentException for an invalid start
     */
    void reserveSlot(OrderUpdateTarget order, AppointmentBookingPolicy.BookingWindow bookingWindow);

    /** Like {@link #reserveSlot}, allowing the administrator's five-minute grid. */
    void reserveAdminSlot(OrderUpdateTarget order, AppointmentBookingPolicy.BookingWindow bookingWindow);

    /**
     * The order retains its original date and status but already carries the target snapshot.
     * Only a changed start must satisfy the current booking horizon.
     * @throws IllegalArgumentException if the new start is invalid
     */
    void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                               OrderStatus targetStatus, boolean offerChanged);

    /** Like {@link #updateSlotReservation}, with administrator grid and payment eligibility checks. */
    void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetVisitDate,
                          OrderStatus targetStatus, boolean offerChanged);

    /** Releases only this order's units, including its technical buffer. */
    void releaseIfReserved(OrderUpdateTarget order);
}
