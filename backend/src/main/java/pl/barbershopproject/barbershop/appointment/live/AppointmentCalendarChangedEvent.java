package pl.barbershopproject.barbershop.appointment.live;

import org.hibernate.Hibernate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/** One transaction-local snapshot per appointment. Only the immutable Change goes on the wire. */
public final class AppointmentCalendarChangedEvent implements TransactionSynchronization {
    public enum Kind { CREATED, UPDATED, RESCHEDULED, CANCELLED, DELETED, PAYMENT_CHANGED }
    record Range(LocalDateTime start, LocalDateTime blockedUntil) {
        static Range of(OrderUpdateTarget order) {
            var offer = order.getBookedOffer();
            var start = order.getVisitDate();
            int buffer = order.getOrderStatus() == OrderStatus.ANULOWANE ? 0 : offer.getBufferMinutes();
            return new Range(start, start.plusMinutes(offer.getDurationMinutes() + buffer));
        }
    }

    record Change(String appointmentId, long version, Kind change, Range previous, Range current) {}

    private final String id;
    private final OrderUpdateTarget order;
    private final Range previous;
    private final long version;
    private Kind kind;
    private boolean paymentChanged;

    private AppointmentCalendarChangedEvent(String id, OrderUpdateTarget order, Kind kind) {
        this.id = id;
        this.order = order;
        this.kind = kind;
        this.version = order.getVersion();
        this.previous = kind == Kind.CREATED ? null : Range.of(order);
        this.paymentChanged = kind == Kind.PAYMENT_CHANGED;
    }

    /** @return whether the changed appointment belongs to a registered order, including after deletion */
    public boolean isRegisteredOrder() {
        return order instanceof Order;
    }

    public static void payment(ApplicationEventPublisher publisher, Payment payment) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return;
        var owner = payment.getOrder() != null ? payment.getOrder() : payment.getGuestOrder();
        if (owner != null) track(publisher, owner, Kind.PAYMENT_CHANGED);
    }

    public static void track(ApplicationEventPublisher publisher, OrderUpdateTarget target, Kind kind) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return;
        var order = (OrderUpdateTarget) Hibernate.unproxy(target);
        String id = order instanceof Order registered ? "order:" + registered.getIdOrder()
                : "guest-order:" + ((GuestOrder) order).getIdGuestOrder();
        for (var sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof AppointmentCalendarChangedEvent existing && existing.id.equals(id)) {
                if (kind == Kind.PAYMENT_CHANGED) existing.paymentChanged = true;
                else if (existing.kind != Kind.CREATED) existing.kind = kind;
                return;
            }
        }
        var pending = new AppointmentCalendarChangedEvent(id, order, kind);
        TransactionSynchronizationManager.registerSynchronization(pending);
        publisher.publishEvent(pending);
    }

    // Read the version after Hibernate has flushed. Never expose the entity to the async writer.
    Change committed() {
        var change = kind;
        if (change == Kind.UPDATED && version == order.getVersion()) {
            if (!paymentChanged) return null;
            change = Kind.PAYMENT_CHANGED;
        }
        if (change != Kind.DELETED && change != Kind.CREATED && change != Kind.PAYMENT_CHANGED
                && order.getOrderStatus() == OrderStatus.ANULOWANE) change = Kind.CANCELLED;
        return new Change(id, order.getVersion(), change, change == Kind.PAYMENT_CHANGED ? null : previous,
                change == Kind.DELETED ? null : Range.of(order));
    }
}
