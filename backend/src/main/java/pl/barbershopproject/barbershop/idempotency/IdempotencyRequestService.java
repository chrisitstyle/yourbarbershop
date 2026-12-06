package pl.barbershopproject.barbershop.idempotency;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.NoSuchElementException;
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

    private static final String REQUEST_NOT_FOUND_MESSAGE = "Nie znaleziono żądania idempotentnego o ID: ";

    private static final String PAYMENT_NOT_FOUND_MESSAGE = "Nie znaleziono płatności o ID: ";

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
        if (request.getPaymentMethod() != PaymentMethod.KARTA_ONLINE) {
            return null;
        }

        Long paymentId = Objects.requireNonNull(
                request.getPaymentId(),
                "Payment ID nie może być null");

        String stripeCheckoutIdempotencyKey = paymentRepository
                .findById(paymentId)
                .orElseThrow(() -> new NoSuchElementException(
                        PAYMENT_NOT_FOUND_MESSAGE + paymentId
                ))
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
                .orElseThrow(() -> new NoSuchElementException(
                        REQUEST_NOT_FOUND_MESSAGE + requestId
                ));
    }
}