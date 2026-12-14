package pl.barbershopproject.barbershop.idempotency.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/**
 * Indicates that an Idempotency-Key cannot be accepted because it was
 * already used for different request data or by a different owner.
 */
public class IdempotencyConflictException extends BusinessException {

    public IdempotencyConflictException(String message) {
        super(message);
    }

    public static IdempotencyConflictException alreadyProcessing() {
        return new IdempotencyConflictException("Żądanie z tym Idempotency-Key jest już przetwarzane");
    }
}
