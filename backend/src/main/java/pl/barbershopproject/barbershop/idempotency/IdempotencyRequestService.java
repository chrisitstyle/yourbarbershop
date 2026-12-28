package pl.barbershopproject.barbershop.idempotency;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestNotFoundException;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Persists and resolves Idempotency-Key records used during order creation.
 *
 * <p>Resource creation is stored inside the order transaction,
 * while final checkout completion is stored in a separate transaction.</p>
 */
@Service
@RequiredArgsConstructor
class IdempotencyRequestService implements IdempotencyRequestManager {

    private final IdempotencyRequestRepository idempotencyRequestRepository;
    private final PaymentRepository paymentRepository;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IdempotencyRequestResult startOrderCreation(
            String idempotencyKey,
            String requestHash,
            Long userId
    ) {
        Objects.requireNonNull(userId, "User ID nie może być null");

        return start(
                IdempotencyOperation.ORDER_CREATION,
                idempotencyKey,
                requestHash,
                userId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IdempotencyRequestResult startGuestOrderCreation(
            String idempotencyKey,
            String requestHash
    ) {
        return start(
                IdempotencyOperation.GUEST_ORDER_CREATION,
                idempotencyKey,
                requestHash,
                null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markResourceCreated(
            Long requestId,
            Long resourceId,
            PaymentCheckoutRequest checkoutRequest
    ) {
        IdempotencyRequest request = getRequiredRequest(requestId);

        request.markResourceCreated(
                resourceId,
                checkoutRequest,
                LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));

        idempotencyRequestRepository.save(request);
    }

    @Override
    // stores the final result independently from the already committed order transaction.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCompleted(
            Long requestId,
            String checkoutUrl
    ) {
        IdempotencyRequest request = getRequiredRequest(requestId);

        request.markCompleted(checkoutUrl, LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));

        idempotencyRequestRepository.save(request);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long registerRescheduling(String key, String hash, long adminId) {
        var operation = IdempotencyOperation.ADMIN_APPOINTMENT_RESCHEDULING;
        return idempotencyRequestRepository.findByOperationAndIdempotencyKey(operation, key)
                .map(request -> {
                    validateReplay(request, hash, adminId);
                    return request.getIdIdempotencyRequest();
                }).orElseGet(() -> registerNew(operation, key, hash, adminId).requestId());
    }

    private static void validateReplay(IdempotencyRequest request, String requestHash, Long ownerUserId) {
        if (!request.hasRequestHash(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key został już użyty dla innych danych żądania"
            );
        }

        if (!request.belongsTo(ownerUserId)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key został już użyty przez innego użytkownika"
            );
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public String lockRescheduling(long requestId) {
        return idempotencyRequestRepository.findForUpdate(requestId).orElseThrow().getReschedulingResult();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeRescheduling(long requestId, String result) {
        getRequiredRequest(requestId).completeRescheduling(result, LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long registerAdminAppointment(String key, String hash, long adminId) {
        return start(IdempotencyOperation.ADMIN_APPOINTMENT_CREATION, key, hash, adminId).requestId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long lockAdminAppointment(long requestId) {
        return idempotencyRequestRepository.findForUpdate(requestId)
                .orElseThrow(() -> new IdempotencyRequestNotFoundException(requestId))
                .getResourceId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeAdminAppointment(long requestId, PaymentCheckoutRequest payment) {
        var request = getRequiredRequest(requestId);
        var now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        // A payment ID uniquely identifies the booking across both reservation tables.
        request.markResourceCreated(payment.paymentId(), payment, now);
        request.markCompleted(null, now);
    }

    private IdempotencyRequestResult start(
            IdempotencyOperation operation,
            String idempotencyKey,
            String requestHash,
            Long ownerUserId
    ) {
        return idempotencyRequestRepository
                .findByOperationAndIdempotencyKey(operation, idempotencyKey)
                .map(request -> resolveExisting(
                        request,
                        requestHash,
                        ownerUserId
                ))
                .orElseGet(() -> registerNew(
                        operation,
                        idempotencyKey,
                        requestHash,
                        ownerUserId
                ));
    }

    private IdempotencyRequestResult registerNew(
            IdempotencyOperation operation,
            String idempotencyKey,
            String requestHash,
            Long ownerUserId
    ) {
        IdempotencyRequest request = IdempotencyRequest.start(
                operation,
                idempotencyKey,
                requestHash,
                ownerUserId,
                LocalDateTime.now(clock.withZone(BUSINESS_ZONE))
        );

        try {
            IdempotencyRequest savedRequest = idempotencyRequestRepository.saveAndFlush(request);

            return new IdempotencyRequestResult(
                    savedRequest.getIdIdempotencyRequest(),
                    IdempotencyResolution.NEW,
                    null,
                    null,
                    null
            );
        } catch (DataIntegrityViolationException exception) {
            throw new IdempotencyRequestCollisionException(
                    "Idempotency-Key został równocześnie użyty przez inne żądanie",
                    exception);
        }
    }

    private IdempotencyRequestResult resolveExisting(
            IdempotencyRequest request,
            String requestHash,
            Long ownerUserId) {
        validateReplay(request, requestHash, ownerUserId);
        return switch (request.getStatus()) {
            case PROCESSING -> new IdempotencyRequestResult(
                    request.getIdIdempotencyRequest(),
                    IdempotencyResolution.IN_PROGRESS,
                    null,
                    null,
                    null
            );

            case RESOURCE_CREATED -> new IdempotencyRequestResult(
                    request.getIdIdempotencyRequest(),
                    IdempotencyResolution.RESOURCE_CREATED,
                    request.getResourceId(),
                    toCheckoutRequest(request),
                    null
            );

            case COMPLETED -> new IdempotencyRequestResult(
                    request.getIdIdempotencyRequest(),
                    IdempotencyResolution.COMPLETED,
                    request.getResourceId(),
                    toCheckoutRequest(request),
                    request.getCheckoutUrl());
        };
    }

    private PaymentCheckoutRequest toCheckoutRequest(
            IdempotencyRequest request) {
        String stripeCheckoutIdempotencyKey =
                getStripeCheckoutIdempotencyKey(request);

        return request.toCheckoutRequest(
                stripeCheckoutIdempotencyKey);
    }

    private String getStripeCheckoutIdempotencyKey(
            IdempotencyRequest request
    ) {
        if (!request.getPaymentMethod().isOnlinePayment()) {
            return null;
        }

        Long paymentId = Objects.requireNonNull(
                request.getPaymentId(),
                "Payment ID nie może być null");

        String stripeCheckoutIdempotencyKey = paymentRepository
                .findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId))
                .getStripeCheckoutIdempotencyKey();

        if (stripeCheckoutIdempotencyKey == null
                || stripeCheckoutIdempotencyKey.isBlank()) {
            throw new IllegalStateException(
                    "Brakuje Stripe Checkout idempotency key dla płatności o ID: "
                            + paymentId);
        }

        return stripeCheckoutIdempotencyKey;
    }

    private IdempotencyRequest getRequiredRequest(Long requestId) {
        Objects.requireNonNull(
                requestId,
                "Idempotency request ID nie może być null");

        return idempotencyRequestRepository.findById(requestId)
                .orElseThrow(() -> new IdempotencyRequestNotFoundException(requestId));
    }
}
