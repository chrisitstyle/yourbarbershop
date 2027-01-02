package pl.barbershopproject.barbershop.admin;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingResponse;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarService;
import pl.barbershopproject.barbershop.appointment.AppointmentReschedulingContext;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentNotFoundException;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.User;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/** Reads move previews and applies registered moves in separate service transactions. */
@Service
@RequiredArgsConstructor
class AppointmentReschedulingService {

    private final AppointmentCalendarService calendarService;
    private final AppointmentAvailabilityService availabilityService;
    private final AppointmentReservation reservation;
    private final IdempotencyRequestManager idempotency;
    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final GuestOrderRepository guests;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    /**
     * Reads eligibility and occupancy in the same transaction without locking units.
     * @param orderType registered or guest order source
     * @param orderId order key within that source
     * @param from first requested salon date
     * @param to first excluded salon date
     * @param includeNext also search for the nearest alternative
     * @return the preview for the observed order version
     * @throws InvalidAppointmentRequestException for an invalid identifier or booking range
     * @throws AppointmentNotFoundException if the visit is missing
     * @throws ReschedulingPolicy.Conflict if the visit cannot be moved
     */
    @Transactional(readOnly = true)
    public AppointmentMoveAvailabilityResponse availability(
            String orderType, long orderId, LocalDate from, LocalDate to, boolean includeNext) {
        AppointmentReschedulingContext context = calendarService.getReschedulingContext(orderType, orderId);
        return availabilityService.moveAvailability(context, from, to, includeNext);
    }

    /**
     * Moves the locked order and its units atomically, or replays the original result.
     * A missing user or email only suppresses the optional after-commit notification.
     * The request lock precedes payment and order locks. Replay returns the stored JSON
     * before checking the current version or producing any new side effects.
     *
     * @param requestId idempotency request registered by {@link AdminAppointmentCommandService}
     * @param orderType registered or guest order source
     * @param orderId order key within that source
     * @param request proposed start, expected version and notification preference
     * @param adminPrincipal administrator requesting the change
     * @return the updated visit times and version or the previously stored result
     * @throws AppointmentNotFoundException if the visit is missing
     * @throws InvalidAppointmentRequestException if the new start is unchanged or invalid
     * @throws ReschedulingPolicy.Conflict if the version is stale or the visit is ineligible, including a visit
     *         without a payment
     * @throws AppointmentSlotTakenException if another appointment occupies the requested time
     */
    @Transactional
    @RetryOnDeadlock
    public AdminReschedulingResponse move(
            long requestId,
            String orderType,
            long orderId,
            AdminReschedulingRequest request,
            UserPrincipal adminPrincipal
    ) {
        String replay = idempotency.lockRescheduling(requestId);
        if (replay != null) {
            return json.readValue(replay, AdminReschedulingResponse.class);
        }

        boolean registered = orderType.equals("order");
        OrderUpdateTarget order = registered ? lockOrder(orderId) : lockGuestOrder(orderId);
        ReschedulingPolicy.checkVersion(order, request.expectedVersion());

        LocalDateTime previousStart = order.getVisitDate();
        LocalDateTime start = request.newStart();
        if (previousStart.equals(start)) {
            throw new InvalidAppointmentRequestException("Unchanged appointment time");
        }

        reservation.updateAdminSlots(order, start, order.getOrderStatus(), false);
        AppointmentCalendarChangedEvent.track(events, order, Kind.RESCHEDULED);
        order.setVisitDate(start);
        entityManager.flush();

        var bookedOffer = order.getBookedOffer();
        LocalDateTime end = start.plusMinutes(bookedOffer.getDurationMinutes());
        LocalDateTime blockedUntil = end.plusMinutes(bookedOffer.getBufferMinutes());
        var rescheduledAppointment = new AdminReschedulingResponse(
                orderType + ":" + orderId, previousStart, start, end, blockedUntil, order.getVersion());
        idempotency.completeRescheduling(requestId, json.writeValueAsString(rescheduledAppointment));

        String recipientEmail = null;

        if (request.sendNotification()) {
            recipientEmail = order instanceof Order registeredOrder
                    ? Optional.ofNullable(registeredOrder.getUser()).map(User::getEmail).orElse(null)
                    : ((GuestOrder) order).getEmail();
        }

        boolean shouldSendNotification = recipientEmail != null && !recipientEmail.isBlank();

        events.publishEvent(new AuditEvent(adminPrincipal.email(),
                registered ? ActionType.ORDER_UPDATED : ActionType.GUEST_ORDER_UPDATED,
                registered ? EntityType.ORDER : EntityType.GUEST_ORDER, Long.toString(orderId),
                json.createObjectNode()
                        .put("previousStart", previousStart.toString())
                        .put("start", start.toString())
                        .put("notificationRequested", shouldSendNotification)
                        .toString()));

        if (shouldSendNotification) {
            events.publishEvent(new AppointmentRescheduledEvent(
                    recipientEmail, bookedOffer.getName(), previousStart, start));
        }

        return rescheduledAppointment;
    }

    /** Locks the payment before the order. A missing payment makes the visit ineligible, not missing. */
    private Order lockOrder(long orderId) {
        payments.findForUpdateByOrder_IdOrder(orderId);
        return orders.findForUpdateByIdOrder(orderId).orElseThrow(AppointmentNotFoundException::new);
    }

    /** Uses the same lock order as {@link #lockOrder}. */
    private GuestOrder lockGuestOrder(long guestOrderId) {
        payments.findForUpdateByGuestOrder_IdGuestOrder(guestOrderId);
        return guests.findForUpdateByIdGuestOrder(guestOrderId).orElseThrow(AppointmentNotFoundException::new);
    }
}
