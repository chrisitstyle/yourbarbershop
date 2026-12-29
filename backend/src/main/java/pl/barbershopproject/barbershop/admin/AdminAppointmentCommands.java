package pl.barbershopproject.barbershop.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.security.UserPrincipal;

/**
 * Coordinates administrator writes outside a transaction. Each registration attempt
 * runs through the manager's proxy in its own transaction. Only registration is
 * retried on a key collision. The write service locks the request and resolves
 * replay inside its own transaction, with a separate retry for deadlocks.
 *
 * <p>Keep hash components in their original order, including nulls and untrimmed
 * input. The administrator ID is checked separately as the owner of the key.</p>
 */
@Service
@RequiredArgsConstructor
class AdminAppointmentCommands {

    private final IdempotencyRequestHasher requestHasher;
    private final IdempotencyRequestManager requestManager;
    private final IdempotencyRetryExecutor retryExecutor;
    private final AdminAppointmentCreationService creationService;
    private final AppointmentReschedulingService reschedulingService;

    /**
     * Registers a booking before attempting to reserve its units.
     *
     * @param key idempotency key scoped to administrator appointment creation
     * @param request validated booking data
     * @param admin authenticated administrator
     * @return the new appointment or its current state read via the original payment ID
     */
    @CacheEvict(value = "guestOrders", allEntries = true, condition = "#request.customer().type().name() == 'GUEST'")
    public AdminAppointmentCreationService.CreatedAppointment create(
            String key, AdminAppointmentCreationRequest request, UserPrincipal admin) {
        var customer = request.customer();
        String requestHash = requestHasher.hash(
                request.offerId(), request.start(), request.sendConfirmation(),
                customer.type(), customer.userId(), customer.firstName(), customer.lastName(),
                customer.phone(), customer.email());

        long requestId = retryExecutor.executeWithCollisionRetry(
                () -> requestManager.registerAdminAppointment(key, requestHash, admin.userId()));

        return creationService.create(requestId, request, admin);
    }

    /**
     * Registers a move before checking the version of the locked appointment.
     *
     * @param key idempotency key scoped to administrator rescheduling
     * @param orderType registered or guest order source
     * @param orderId order key within that source
     * @param request validated move and notification preference
     * @param admin authenticated administrator
     * @return the original move result even if the visit has since changed
     */
    @CacheEvict(value = "guestOrders", allEntries = true)
    public AppointmentReschedulingService.Result move(
            String key, String orderType, long orderId, AdminReschedulingRequest request, UserPrincipal admin) {
        String requestHash = requestHasher.hash(
                orderType, orderId, request.newStart(), request.expectedVersion(), request.sendNotification());

        long requestId = retryExecutor.executeWithCollisionRetry(
                () -> requestManager.registerRescheduling(key, requestHash, admin.userId()));

        return reschedulingService.move(requestId, orderType, orderId, request, admin);
    }
}
