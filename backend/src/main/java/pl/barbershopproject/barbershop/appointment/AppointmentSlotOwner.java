package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;

/**
 * Identifies an appointment for both move previews and slot writes.
 * Exactly one order key is present, since the two tables can assign the same numeric ID.
 */
record AppointmentSlotOwner(Long orderId, Long guestOrderId) {

    AppointmentSlotOwner {
        if ((orderId == null) == (guestOrderId == null)) {
            throw new IllegalArgumentException("Exactly one appointment order ID is required");
        }
    }

    /** Uses the persisted order's primary key in the column corresponding to its type. */
    static AppointmentSlotOwner of(OrderUpdateTarget order) {
        return switch (order) {
            case Order registered -> new AppointmentSlotOwner(registered.getIdOrder(), null);
            case GuestOrder guest -> new AppointmentSlotOwner(null, guest.getIdGuestOrder());
            default -> throw new IllegalArgumentException("Nieznany typ zamówienia");
        };
    }
}
