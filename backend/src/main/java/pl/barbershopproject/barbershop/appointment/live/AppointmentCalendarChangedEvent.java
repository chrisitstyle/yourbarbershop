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

/**
 * Aggregates changes by order type and ID within one transaction. The first call
 * captures the original range and publishes one event for transactional listeners.
 * Later calls update the same pending event. Only the immutable {@link Change}
 * is sent to calendar clients after commit.
 */
public final class AppointmentCalendarChangedEvent implements TransactionSynchronization {

    /** Calendar change codes exposed to subscribers. */
    public enum Kind {
        /** A new appointment without a previous range. */
        CREATED,
        /** An order edit that advanced the version. */
        UPDATED,
        /** A move through the dedicated rescheduling operation. */
        RESCHEDULED,
        /** A cancellation, including expiry of an unpaid reservation. */
        CANCELLED,
        /** Removal of an appointment, with no current range. */
        DELETED,
        /** A payment or refund change without a separate appointment change. */
        PAYMENT_CHANGED
    }

    /**
     * Half-open calendar interval in salon time. A cancelled visit remains visible
     * for the service duration even though its units have been released.
     *
     * @param start visit start
     * @param blockedUntil service end including the buffer unless cancelled
     */
    record Range(LocalDateTime start, LocalDateTime blockedUntil) {

        static Range of(OrderUpdateTarget order) {
            var bookedOffer = order.getBookedOffer();
            LocalDateTime start = order.getVisitDate();
            int bufferMinutes = order.getOrderStatus() == OrderStatus.ANULOWANE ? 0 : bookedOffer.getBufferMinutes();

            return new Range(start, start.plusMinutes(bookedOffer.getDurationMinutes() + bufferMinutes));
        }
    }

    /**
     * @param appointmentId source-prefixed order ID
     * @param version order version after flush
     * @param change effective change after aggregation
     * @param previous initial range, absent for creation and payment-only changes
     * @param current final range, absent for deletion
     */
    record Change(String appointmentId, long version, Kind change, Range previous, Range current) {}

    private final String appointmentId;
    private final OrderUpdateTarget order;
    private final Range previous;
    private final long initialVersion;

    private Kind kind;
    private boolean paymentChanged;

    private AppointmentCalendarChangedEvent(String appointmentId, OrderUpdateTarget order, Kind kind) {
        this.appointmentId = appointmentId;
        this.order = order;
        this.kind = kind;
        this.initialVersion = order.getVersion();
        this.previous = kind == Kind.CREATED ? null : Range.of(order);
        this.paymentChanged = kind == Kind.PAYMENT_CHANGED;
    }

    /**
     * Identifies changes relevant to the registered order cache, including deletions.
     *
     * @return true for a registered order even when its user link is absent
     */
    public boolean isRegisteredOrder() {
        return order instanceof Order;
    }

    /**
     * Tracks a payment or refund change. Does nothing outside an active transaction
     * or when the payment has no associated order.
     *
     * @param publisher application event publisher
     * @param payment payment associated with a registered or guest order
     */
    public static void payment(ApplicationEventPublisher publisher, Payment payment) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }

        OrderUpdateTarget owner = payment.getOrder() != null ? payment.getOrder() : payment.getGuestOrder();
        if (owner != null) {
            track(publisher, owner, Kind.PAYMENT_CHANGED);
        }
    }

    /**
     * Tracks a change before mutating an existing order or after inserting a new one.
     * Creation takes precedence over subsequent changes. Otherwise the latest order
     * change takes precedence over a payment change. Outside a transaction this is a no-op.
     *
     * @param publisher application event publisher
     * @param target persisted registered or guest order in the current transaction
     * @param kind change being applied
     */
    public static void track(ApplicationEventPublisher publisher, OrderUpdateTarget target, Kind kind) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }

        var order = (OrderUpdateTarget) Hibernate.unproxy(target);
        String appointmentId = order instanceof Order registered ? "order:" + registered.getIdOrder()
                : "guest-order:" + ((GuestOrder) order).getIdGuestOrder();

        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof AppointmentCalendarChangedEvent existing
                    && existing.appointmentId.equals(appointmentId)) {
                if (kind == Kind.PAYMENT_CHANGED) {
                    existing.paymentChanged = true;
                } else if (existing.kind != Kind.CREATED) {
                    existing.kind = kind;
                }
                return;
            }
        }

        var pending = new AppointmentCalendarChangedEvent(appointmentId, order, kind);
        TransactionSynchronizationManager.registerSynchronization(pending);
        publisher.publishEvent(pending);
    }

    /**
     * Reads the final version after Hibernate has flushed. An unchanged edit can still
     * carry a payment change. A cancelled order edit or move is reported as a cancellation.
     *
     * @return the committed change, or null for a version-neutral edit without a payment change
     */
    Change committed() {
        Kind change = kind;
        if (change == Kind.UPDATED && initialVersion == order.getVersion()) {
            if (!paymentChanged) {
                return null;
            }
            change = Kind.PAYMENT_CHANGED;
        }

        if (change != Kind.DELETED && change != Kind.CREATED && change != Kind.PAYMENT_CHANGED
                && order.getOrderStatus() == OrderStatus.ANULOWANE) {
            change = Kind.CANCELLED;
        }

        return new Change(appointmentId, order.getVersion(), change,
                change == Kind.PAYMENT_CHANGED ? null : previous,
                change == Kind.DELETED ? null : Range.of(order));
    }
}
