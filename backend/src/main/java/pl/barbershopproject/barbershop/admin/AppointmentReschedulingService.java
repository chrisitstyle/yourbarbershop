package pl.barbershopproject.barbershop.admin;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarService;
import pl.barbershopproject.barbershop.appointment.AppointmentReschedulingContext;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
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
import java.util.NoSuchElementException;
import java.util.Optional;

/** Reads move previews and applies registered moves in separate service transactions. */
@Service
@RequiredArgsConstructor
class AppointmentReschedulingService {

    private final AppointmentCalendarService calendarService;
    private final AppointmentAvailabilityService availability;
    private final AppointmentReservation reservation;
    private final IdempotencyRequestManager idempotency;
    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final GuestOrderRepository guests;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    record Result(String id, LocalDateTime previousStart, LocalDateTime start, LocalDateTime end,
                  LocalDateTime blockedUntil, long version) {}

    /**
     * Reads eligibility and occupancy in the same transaction without locking units.
     * @param type registered or guest order source
     * @param id order key within that source
     * @param from first requested salon date
     * @param to first excluded salon date
     * @param includeNext also search for the nearest alternative
     * @return the preview for the observed order version
     * @throws IllegalArgumentException for an invalid identifier or booking range
     * @throws NoSuchElementException if the visit is missing
     * @throws ReschedulingPolicy.Conflict if the visit cannot be moved
     */
    @Transactional(readOnly = true)
    public AppointmentMoveAvailabilityResponse availability(String type, long id, LocalDate from,
                                                             LocalDate to, boolean includeNext) {
        AppointmentReschedulingContext context = calendarService.getReschedulingContext(type, id);
        return availability.moveAvailability(context, from, to, includeNext);
    }

    /**
     * Moves the locked order and its units atomically, or replays the original result.
     * A missing user or email only suppresses the optional after-commit notification.
     * The request lock precedes payment and order locks. Replay returns the stored JSON
     * before checking the current version or producing any new side effects.
     *
     * @param requestId idempotency request registered by {@link AdminAppointmentCommands}
     * @param type registered or guest order source
     * @param id order key within that source
     * @param request proposed start, expected version and notification preference
     * @param admin administrator requesting the change
     * @return the updated visit times and version or the previously stored result
     * @throws NoSuchElementException if the order or payment is missing
     * @throws IllegalArgumentException if the new start is unchanged or invalid
     * @throws ReschedulingPolicy.Conflict if the version is stale or the visit is ineligible
     * @throws AppointmentSlotTakenException if another appointment occupies the requested time
     */
    @Transactional
    @RetryOnDeadlock
    public Result move(
            long requestId, String type, long id, AdminReschedulingRequest request, UserPrincipal admin) {
        String replay = idempotency.lockRescheduling(requestId);
        if (replay != null) {
            return json.readValue(replay, Result.class);
        }

        boolean registered = type.equals("order");
        var payment = (registered ? payments.findForUpdateByOrder_IdOrder(id)
                : payments.findForUpdateByGuestOrder_IdGuestOrder(id)).orElseThrow(NoSuchElementException::new);
        OrderUpdateTarget order = registered ? orders.findForUpdateByIdOrder(id).orElseThrow()
                : guests.findForUpdateByIdGuestOrder(id).orElseThrow();
        ReschedulingPolicy.checkVersion(order, request.expectedVersion());

        LocalDateTime previous = order.getVisitDate();
        LocalDateTime start = request.newStart();
        if (previous.equals(start)) {
            throw new IllegalArgumentException("Unchanged appointment time");
        }

        reservation.updateAdminSlots(order, start, order.getOrderStatus(), false);
        AppointmentCalendarChangedEvent.track(events, order, Kind.RESCHEDULED);
        order.setVisitDate(start);
        entityManager.flush();

        var snapshot = order.getBookedOffer();
        var end = start.plusMinutes(snapshot.getDurationMinutes());
        var result = new Result(type + ":" + id, previous, start, end, end.plusMinutes(snapshot.getBufferMinutes()), order.getVersion());
        idempotency.completeRescheduling(requestId, json.writeValueAsString(result));

        String recipientEmail = null;

        if (request.sendNotification()) {
            recipientEmail = order instanceof Order registeredOrder
                    ? Optional.ofNullable(registeredOrder.getUser()).map(User::getEmail).orElse(null)
                    : payment.getGuestOrder().getEmail();
        }

        boolean shouldSendNotification = recipientEmail != null && !recipientEmail.isBlank();

        events.publishEvent(new AuditEvent(admin.email(), registered ? ActionType.ORDER_UPDATED : ActionType.GUEST_ORDER_UPDATED,
                registered ? EntityType.ORDER : EntityType.GUEST_ORDER, Long.toString(id),
                json.createObjectNode()
                        .put("previousStart", previous.toString())
                        .put("start", start.toString())
                        .put("notificationRequested", shouldSendNotification)
                        .toString()));

        if (shouldSendNotification) {
            events.publishEvent(new AppointmentRescheduledEvent(recipientEmail, snapshot.getName(), previous, start));
        }
        return result;
    }
}
