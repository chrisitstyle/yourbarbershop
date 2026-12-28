package pl.barbershopproject.barbershop.idempotency;

import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;

/**
 * Provides the application-facing operations required to register,
 * resume and complete idempotent order creation requests.
 */
public interface IdempotencyRequestManager {

    /** Binds the key to one administrator and payload even if booking later rolls back. */
    long registerRescheduling(String key, String hash, long adminId);
    String lockRescheduling(long requestId);
    void completeRescheduling(long requestId, String result);

    long registerAdminAppointment(String key, String hash, long adminId);

    /** Serializes concurrent retries and returns the payment ID of a committed booking. */
    Long lockAdminAppointment(long requestId);

    void completeAdminAppointment(long requestId, PaymentCheckoutRequest payment);

    /**
     * Registers or resolves an authenticated order creation request.
     */
    IdempotencyRequestResult startOrderCreation(
            String idempotencyKey,
            String requestHash,
            Long userId
    );

    /**
     * Registers or resolves a guest order creation request.
     */
    IdempotencyRequestResult startGuestOrderCreation(
            String idempotencyKey,
            String requestHash
    );

    /**
     * Stores the order and payment data created inside the current transaction.
     */
    void markResourceCreated(
            Long requestId,
            Long resourceId,
            PaymentCheckoutRequest checkoutRequest
    );

    /**
     * Stores the final checkout result in a separate transaction.
     */
    void markCompleted(
            Long requestId,
            String checkoutUrl
    );
}
