package pl.barbershopproject.barbershop.order.event;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.event.OnlinePaymentPendingEvent;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import static pl.barbershopproject.barbershop.utils.SecurityUtils.getActorEmailSafely;

/**
 * Publishes audit and notification events related to registered-user orders.
 *
 * <p>This component separates event publishing responsibilities from
 * order processing services, allowing them to focus on coordinating
 * order creation, update and deletion operations.</p>
 */
@Component
@RequiredArgsConstructor
public class OrderEvents {

    private final ApplicationEventPublisher eventPublisher;
    private final AuditDetailsFactory auditDetails;

    /** A successful replay refers to an existing order and must not send a new confirmation. */
    public record CreationReplayed(long orderId) {}

    /**
     * Publishes the replay after completion, outside the original creation transaction.
     * @param orderId identifier of the previously created order
     */
    public void creationReplayed(long orderId) {
        eventPublisher.publishEvent(new CreationReplayed(orderId));
    }

    /**
     * Publishes events associated with the creation of an order.
     *
     * <p>An audit event is always published. For online payments,
     * an event requesting the customer to complete the payment is published.
     * For offline payment methods, an order confirmation event is published.</p>
     *
     * @param order newly created order
     * @param payment payment associated with the order
     */
    public void created(Order order, Payment payment) {
        publishCreationAudit(order, order.getUser().getEmail());
        if (payment.getPaymentMethod().isOnlinePayment()) {
            publishOnlinePaymentPending(order, payment);
            return;
        }
        publishConfirmation(order, payment);
    }

    public void createdByAdmin(Order order, Payment payment, String actorEmail, boolean sendConfirmation) {
        publishCreationAudit(order, actorEmail);
        if (sendConfirmation && order.getUser().getEmail() != null && !order.getUser().getEmail().isBlank()) {
            publishConfirmation(order, payment);
        }
    }

    public void trackCalendarChange(Order order, Kind kind) {
        AppointmentCalendarChangedEvent.track(eventPublisher, order, kind);
    }

    private void publishCreationAudit(Order order, String actorEmail) {
        trackCalendarChange(order, Kind.CREATED);
        eventPublisher.publishEvent(new AuditEvent(
                actorEmail,
                ActionType.ORDER_CREATED,
                EntityType.ORDER,
                String.valueOf(order.getIdOrder()),
                auditDetails.orderCreated(
                        order.getOffer().getKind(), order.getOffer().getCost(), order.getVisitDate())
        ));

    }

    /**
     * Publishes an audit event associated with an order update.
     *
     * <p>The event contains the previous orderStatus, the current orderStatus
     * and the updated appointment date.</p>
     *
     * @param order updated order
     * @param oldOrderStatus orderStatus assigned to the order before the update
     */
    public void updated(Order order, OrderStatus oldOrderStatus) {
        updated(order, oldOrderStatus, order.getVisitDate());
    }

    public void updated(Order order, OrderStatus oldOrderStatus, java.time.LocalDateTime previousStart) {
        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.ORDER_UPDATED,
                EntityType.ORDER,
                String.valueOf(order.getIdOrder()),
                auditDetails.orderUpdated(oldOrderStatus, order.getOrderStatus(), order.getVisitDate(), previousStart)
        ));
    }

    /**
     * Publishes an audit event associated with the deletion of an order.
     *
     * @param idOrder identifier of the deleted order
     */
    public void deleted(Long idOrder) {
        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.ORDER_DELETED,
                EntityType.ORDER,
                String.valueOf(idOrder),
                null
        ));
    }

    /**
     * Publishes an order confirmation event for the registered customer.
     *
     * <p>The event contains the customer details, appointment information,
     * selected offer and payment state.</p>
     *
     * @param order order for which the confirmation is published
     * @param payment payment associated with the order
     */
    private void publishConfirmation(Order order, Payment payment) {
        eventPublisher.publishEvent(new OrderCreatedEvent(
                order.getUser().getEmail(),
                order.getUser().getFirstname(),
                order.getVisitDate(),
                order.getOffer().getKind(),
                order.getOffer().getCost(),
                payment.getPaymentMethod(),
                payment.getPaymentStatus()
        ));
    }

    /**
     * Publishes an event informing the registered customer that
     * an online payment is awaiting completion.
     *
     * @param order order awaiting online payment
     * @param payment payment associated with the order
     */
    private void publishOnlinePaymentPending(
            Order order,
            Payment payment
    ) {
        eventPublisher.publishEvent(new OnlinePaymentPendingEvent(
                payment.getIdPayment(),
                order.getUser().getEmail(),
                order.getUser().getFirstname(),
                order.getVisitDate(),
                order.getBookedOffer().getName(),
                order.getBookedOffer().getPrice(),
                payment.getCheckoutHoldUntil()
        ));
    }
}
