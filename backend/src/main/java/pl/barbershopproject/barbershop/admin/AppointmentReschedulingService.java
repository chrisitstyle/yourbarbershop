package pl.barbershopproject.barbershop.admin;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.*;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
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
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.NoSuchElementException;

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

    @Transactional
    @RetryOnDeadlock
    public Result move(long requestId, String type, long id, AdminReschedulingController.Request request, UserPrincipal admin) {
        String replay = idempotency.lockRescheduling(requestId);
        if (replay != null) return json.readValue(replay, Result.class);

        boolean registered = type.equals("order");
        var payment = (registered ? payments.findForUpdateByOrder_IdOrder(id)
                : payments.findForUpdateByGuestOrder_IdGuestOrder(id)).orElseThrow(NoSuchElementException::new);
        OrderUpdateTarget order = registered ? orders.findForUpdateByIdOrder(id).orElseThrow()
                : guests.findForUpdateByIdGuestOrder(id).orElseThrow();
        ReschedulingPolicy.checkVersion(order, request.expectedVersion());
        var previous = order.getVisitDate();
        var start = request.newStart();
        if (previous.equals(start)) throw new IllegalArgumentException("Unchanged appointment time");
        reservation.updateAdminSlots(order, start, order.getOrderStatus(), false);
        AppointmentCalendarChangedEvent.track(events, order, Kind.RESCHEDULED);
        order.setVisitDate(start);
        entityManager.flush();

        var snapshot = order.getBookedOffer();
        var end = start.plusMinutes(snapshot.getDurationMinutes());
        var result = new Result(type + ":" + id, previous, start, end, end.plusMinutes(snapshot.getBufferMinutes()), order.getVersion());
        idempotency.completeRescheduling(requestId, json.writeValueAsString(result));
        String email = order instanceof Order customer ? customer.getUser().getEmail() : payment.getGuestOrder().getEmail();
        boolean notify = request.sendNotification() && email != null && !email.isBlank();
        events.publishEvent(new AuditEvent(admin.email(), registered ? ActionType.ORDER_UPDATED : ActionType.GUEST_ORDER_UPDATED,
                registered ? EntityType.ORDER : EntityType.GUEST_ORDER, Long.toString(id),
                json.createObjectNode().put("previousStart", previous.toString()).put("start", start.toString())
                        .put("notificationRequested", notify).toString()));
        if (notify) events.publishEvent(new AppointmentRescheduledEvent(email, snapshot.getName(), previous, start));
        return result;
    }
}
