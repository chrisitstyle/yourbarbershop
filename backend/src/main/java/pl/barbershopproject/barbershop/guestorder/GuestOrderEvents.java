package pl.barbershopproject.barbershop.guestorder;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.event.OnlinePaymentPendingEvent;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import static pl.barbershopproject.barbershop.utils.SecurityUtils.getActorEmailSafely;

/**
 * Publishes audit and notification events related to guest orders.
 *
 * <p>This component separates event publishing responsibilities from
 * {@link GuestOrderService}, allowing the service to focus on coordinating
 * the guest order processing flow.</p>
 */
@Component
@RequiredArgsConstructor
class GuestOrderEvents {

    private final ApplicationEventPublisher eventPublisher;
    private final AuditDetailsFactory auditDetails;

    /**
     * Publishes events associated with the creation of a guest order.
     *
     * <p>An audit event is always published. For online payments,
     * an event requesting the guest customer to complete the payment is published.
     * For offline payment methods, an order confirmation event is published.</p>
     *
     * @param guestOrder newly created guest order
     * @param payment payment associated with the guest order
     */
    void created(GuestOrder guestOrder, Payment payment) {
        publishCreationAudit(guestOrder, guestOrder.getEmail());
        if (payment.getPaymentMethod().isOnlinePayment()) {
            publishOnlinePaymentPending(guestOrder, payment);
            return;
        }
        publishConfirmation(guestOrder, payment);
    }

    void createdByAdmin(GuestOrder guestOrder, Payment payment, String actorEmail, boolean sendConfirmation) {
        publishCreationAudit(guestOrder, actorEmail);
        if (sendConfirmation && guestOrder.getEmail() != null && !guestOrder.getEmail().isBlank()) {
            publishConfirmation(guestOrder, payment);
        }
    }

    public void trackCalendarChange(GuestOrder guestOrder, Kind kind) {
        AppointmentCalendarChangedEvent.track(eventPublisher, guestOrder, kind);
    }

    private void publishCreationAudit(GuestOrder guestOrder, String actorEmail) {
        trackCalendarChange(guestOrder, Kind.CREATED);
        eventPublisher.publishEvent(new AuditEvent(
                actorEmail,
                ActionType.GUEST_ORDER_CREATED,
                EntityType.GUEST_ORDER,
                String.valueOf(guestOrder.getIdGuestOrder()),
                auditDetails.orderCreated(
                        guestOrder.getOffer().getKind(), guestOrder.getOffer().getCost(), guestOrder.getVisitDate())
        ));

    }

    /**
     * Publishes an audit event associated with a guest order update.
     *
     * <p>The event contains the previous orderStatus, the current orderStatus and
     * the updated appointment date.</p>
     *
     * @param guestOrder updated guest order
     * @param oldOrderStatus orderStatus assigned to the guest order before the update
     */
    void updated(GuestOrder guestOrder, OrderStatus oldOrderStatus) {
        updated(guestOrder, oldOrderStatus, guestOrder.getVisitDate());
    }

    void updated(GuestOrder guestOrder, OrderStatus oldOrderStatus, java.time.LocalDateTime previousStart) {
        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.GUEST_ORDER_UPDATED,
                EntityType.GUEST_ORDER,
                String.valueOf(guestOrder.getIdGuestOrder()),
                auditDetails.orderUpdated(oldOrderStatus, guestOrder.getOrderStatus(), guestOrder.getVisitDate(), previousStart)
        ));
    }

    /**
     * Publishes an audit event associated with the deletion of a guest order.
     *
     * @param idGuestOrder identifier of the deleted guest order
     */
    void deleted(Long idGuestOrder) {
        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.GUEST_ORDER_DELETED,
                EntityType.GUEST_ORDER,
                String.valueOf(idGuestOrder),
                null
        ));
    }

    /**
     * Publishes an order confirmation event for a guest customer.
     *
     * <p>The event contains the customer details, appointment information,
     * selected offer and payment state.</p>
     *
     * @param guestOrder guest order for which the confirmation is published
     * @param payment payment associated with the guest order
     */
    private void publishConfirmation(
            GuestOrder guestOrder,
            Payment payment
    ) {
        eventPublisher.publishEvent(new OrderCreatedEvent(
                guestOrder.getEmail(),
                guestOrder.getFirstname(),
                guestOrder.getVisitDate(),
                guestOrder.getOffer().getKind(),
                guestOrder.getOffer().getCost(),
                payment.getPaymentMethod(),
                payment.getPaymentStatus()
        ));
    }

    /**
     * Publishes an event informing the guest customer that
     * an online payment is awaiting completion.
     *
     * @param guestOrder guest order awaiting online payment
     * @param payment payment associated with the guest order
     */
    private void publishOnlinePaymentPending(
            GuestOrder guestOrder,
            Payment payment
    ) {
        eventPublisher.publishEvent(new OnlinePaymentPendingEvent(
                payment.getIdPayment(),
                guestOrder.getEmail(),
                guestOrder.getFirstname(),
                guestOrder.getVisitDate(),
                guestOrder.getBookedOffer().getName(),
                guestOrder.getBookedOffer().getPrice(),
                payment.getCheckoutHoldUntil()
        ));
    }
}
