package pl.barbershopproject.barbershop.appointment;

import org.springframework.transaction.IllegalTransactionStateException;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Changes five-minute units for registered and guest orders in the caller's write transaction.
 * The caller persists a new order before claiming units. For edits, moves, explicit cancellations
 * and deletions, it requests the payment lock before the order lock, then changes the units.
 * Checkout expiry holds the payment write lock and uses its associated order without a separate
 * order lock query. In both paths release precedes marking the order cancelled.
 * Let failures propagate so order and unit changes roll back together.
 */
public interface AppointmentReservation {

    /**
     * Claims the service and buffer for a customer booking on the quarter-hour grid.
     *
     * @param order persisted order with the start and service snapshot
     * @param bookingWindow same salon time and horizon used before inserting the order
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for a missing start
     * @throws InvalidAppointmentRequestException for an invalid start or an interval outside opening hours
     * @throws AppointmentSlotTakenException if any required unit is occupied
     */
    void reserveSlot(OrderUpdateTarget order, BookingWindow bookingWindow);

    /**
     * Claims the service and buffer for an administrator booking on the five-minute grid.
     *
     * @param order persisted order with the start and service snapshot
     * @param bookingWindow same salon time and horizon used before inserting the order
     * @throws IllegalTransactionStateException without an active transaction
     * @throws IllegalArgumentException for a missing start
     * @throws InvalidAppointmentRequestException for an invalid start or an interval outside opening hours
     * @throws AppointmentSlotTakenException if any required unit is occupied
     */
    void reserveAdminSlot(OrderUpdateTarget order, BookingWindow bookingWindow);

    /**
     * Updates units on the five-minute administrator grid for order edits and dedicated moves.
     * A service change can keep an existing start even beyond the current booking horizon.
     * A changed start requires an eligible payment, no refund and a date within the current horizon.
     *
     * @param order locked order with original start and status but the target service snapshot
     * @param targetStart proposed salon-local start
     * @param targetStatus proposed status, with cancellation releasing the units
     * @param offerChanged whether a different offer ID was selected, even if the booked values match
     * @throws IllegalTransactionStateException without an active transaction
     * @throws InvalidAppointmentRequestException for an invalid start or interval
     * @throws ReschedulingPolicy.Conflict if the appointment cannot be moved
     * @throws AppointmentSlotTakenException if another order occupies a required unit
     */
    void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetStart,
                          OrderStatus targetStatus, boolean offerChanged);

    /**
     * Releases only this order's units, including its buffer. Already cancelled orders are skipped.
     * The caller serializes the operation as described in {@link AppointmentReservation}.
     *
     * @param order current order before cancellation or deletion
     * @throws IllegalTransactionStateException without an active transaction
     */
    void releaseIfReserved(OrderUpdateTarget order);
}
