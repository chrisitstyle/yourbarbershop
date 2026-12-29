package pl.barbershopproject.barbershop.appointment;

import org.springframework.transaction.IllegalTransactionStateException;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Changes five-minute units for registered and guest orders in the caller's write transaction.
 * For existing visits the caller locks the payment before the order and applies the new start
 * and status only after the unit change succeeds. Let failures propagate so the transaction
 * rolls back both the order and its units.
 */
public interface AppointmentReservation {

    /**
     * Claims the service and buffer for a customer booking on the quarter-hour grid.
     * @param order persisted order with the start and service snapshot
     * @param bookingWindow same salon time and horizon used before inserting the order
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for a missing or invalid start or an interval outside opening hours
     * @throws AppointmentSlotTakenException if any required unit is occupied
     */
    void reserveSlot(OrderUpdateTarget order, BookingWindow bookingWindow);

    /**
     * Claims the service and buffer for an administrator booking on the five-minute grid.
     * @param order persisted order with the start and service snapshot
     * @param bookingWindow same salon time and horizon used before inserting the order
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for a missing or invalid start or an interval outside opening hours
     * @throws AppointmentSlotTakenException if any required unit is occupied
     */
    void reserveAdminSlot(OrderUpdateTarget order, BookingWindow bookingWindow);

    /**
     * Applies the customer grid to new starts. A service change may keep a previously reserved
     * five-minute start. Only a changed start must satisfy the current booking horizon.
     * Both administrator order edit endpoints use {@link #updateAdminSlots} instead.
     * @param order locked order with original start and status but the target service snapshot
     * @param targetStart proposed salon-local start
     * @param targetStatus proposed status, with cancellation releasing the units
     * @param offerChanged whether the booked service snapshot changed
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for an invalid start or interval
     * @throws AppointmentSlotTakenException if another order occupies a required unit
     */
    void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetStart,
                               OrderStatus targetStatus, boolean offerChanged);

    /**
     * Updates units on the administrator grid for order edits and dedicated moves.
     * A changed start requires an eligible payment, no refund and a date within the current horizon.
     * @param order locked order with original start and status but the target service snapshot
     * @param targetStart proposed salon-local start
     * @param targetStatus proposed status, with cancellation releasing the units
     * @param offerChanged whether the booked service snapshot changed
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for an invalid start or interval
     * @throws ReschedulingPolicy.Conflict if the appointment cannot be moved
     * @throws AppointmentSlotTakenException if another order occupies a required unit
     */
    void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetStart,
                          OrderStatus targetStatus, boolean offerChanged);

    /**
     * Releases only this order's units, including its buffer. Already cancelled orders are skipped.
     * @param order locked order before changing its status or deleting it
     * @throws IllegalTransactionStateException without an active transaction
     */
    void releaseIfReserved(OrderUpdateTarget order);
}
