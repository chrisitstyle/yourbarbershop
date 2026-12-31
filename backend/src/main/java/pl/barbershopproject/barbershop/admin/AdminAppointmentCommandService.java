package pl.barbershopproject.barbershop.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationResponse;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCustomerRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingResponse;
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
class AdminAppointmentCommandService {

    private final IdempotencyRequestHasher requestHasher;
    private final IdempotencyRequestManager requestManager;
    private final IdempotencyRetryExecutor retryExecutor;
    private final AdminAppointmentCreationService creationService;
    private final AppointmentReschedulingService reschedulingService;

    /**
     * Registers a booking before attempting to reserve its units.
     *
     * @param idempotencyKey idempotency key scoped to administrator appointment creation
     * @param request validated booking data
     * @param adminPrincipal authenticated administrator
     * @return the new appointment or its current state read via the original payment ID
     */
    @CacheEvict(value = "guestOrders", allEntries = true, condition = "#request.customer().type().name() == 'GUEST'")
    public AdminAppointmentCreationResponse create(
            String idempotencyKey, AdminAppointmentCreationRequestDTO request, UserPrincipal adminPrincipal) {
        AdminAppointmentCustomerRequestDTO customer = request.customer();
        String requestHash = requestHasher.hash(
                request.offerId(), request.start(), request.sendConfirmation(),
                customer.type(), customer.userId(), customer.firstName(), customer.lastName(),
                customer.phone(), customer.email());

        long requestId = retryExecutor.executeWithCollisionRetry(
                () -> requestManager.registerAdminAppointment(idempotencyKey, requestHash, adminPrincipal.userId()));

        return creationService.create(requestId, request, adminPrincipal);
    }

    /**
     * Registers a move before checking the version of the locked appointment.
     *
     * @param idempotencyKey idempotency key scoped to administrator rescheduling
     * @param orderType registered or guest order source
     * @param orderId order key within that source
     * @param request validated move and notification preference
     * @param adminPrincipal authenticated administrator
     * @return the original move result even if the visit has since changed
     */
    @CacheEvict(value = "guestOrders", allEntries = true)
    public AdminReschedulingResponse move(
            String idempotencyKey,
            String orderType,
            long orderId,
            AdminReschedulingRequest request,
            UserPrincipal adminPrincipal
    ) {
        String requestHash = requestHasher.hash(
                orderType, orderId, request.newStart(), request.expectedVersion(), request.sendNotification());

        long requestId = retryExecutor.executeWithCollisionRetry(
                () -> requestManager.registerRescheduling(idempotencyKey, requestHash, adminPrincipal.userId()));

        return reschedulingService.move(requestId, orderType, orderId, request, adminPrincipal);
    }
}
