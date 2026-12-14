package pl.barbershopproject.barbershop.idempotency;

import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;

import java.util.function.Supplier;

/**
 * Retries a registration collision once so the next transaction can resolve the
 * idempotency request committed by a competing caller.
 *
 * <p>Call outside a transaction. Each attempt must invoke the transactional
 * Spring bean through its proxy so that rollback finishes before the retry.
 * The caller must reuse the same request data, owner, idempotency key and hash
 * and keep post-commit work outside the supplied operation.</p>
 */
@Component
public class IdempotencyRetryExecutor {

    /**
     * Executes the operation at most twice, retrying only after an
     * {@link IdempotencyRequestCollisionException}. All other exceptions
     * propagate unchanged from either attempt.
     *
     * @param operation the transactional operation to invoke on each attempt
     * @param <T> the operation's result type
     * @return the result of the first successful attempt
     * @throws IdempotencyConflictException via {@link IdempotencyConflictException#alreadyProcessing()}
     *         if both attempts encounter a registration collision
     */
    public <T> T executeWithCollisionRetry(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (IdempotencyRequestCollisionException _) {
            // The competing request may now be visible in a fresh transaction.
        }

        try {
            return operation.get();
        } catch (IdempotencyRequestCollisionException _) {
            throw IdempotencyConflictException.alreadyProcessing();
        }
    }
}
