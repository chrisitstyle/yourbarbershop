package pl.barbershopproject.barbershop.idempotency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyRetryExecutorTest {

    private final IdempotencyRetryExecutor executor = new IdempotencyRetryExecutor();

    @Mock
    private Supplier<Object> operation;

    @Test
    void shouldReturnOriginalResultWithoutRetryWhenFirstAttemptSucceeds() {
        Object result = new Object();
        when(operation.get()).thenReturn(result);

        assertThat(executor.executeWithCollisionRetry(operation)).isSameAs(result);

        verify(operation).get();
    }

    @Test
    void shouldReturnRetryResultWhenFirstAttemptCollides() {
        Object result = new Object();
        when(operation.get()).thenThrow(collision()).thenReturn(result);

        assertThat(executor.executeWithCollisionRetry(operation)).isSameAs(result);

        verify(operation, times(2)).get();
    }

    @Test
    void shouldReportAlreadyProcessingWhenBothAttemptsCollide() {
        when(operation.get()).thenThrow(collision(), collision());

        assertThatThrownBy(() -> executor.executeWithCollisionRetry(operation))
                .isExactlyInstanceOf(IdempotencyConflictException.class)
                .hasMessage("Żądanie z tym Idempotency-Key jest już przetwarzane");

        verify(operation, times(2)).get();
    }

    @Test
    void shouldPropagateIdempotencyConflictWithoutRetry() {
        var conflict = new IdempotencyConflictException("Different request hash");
        when(operation.get()).thenThrow(conflict);

        assertThatThrownBy(() -> executor.executeWithCollisionRetry(operation)).isSameAs(conflict);

        verify(operation).get();
    }

    @Test
    void shouldPropagateTechnicalFailureWithoutRetryEvenWhenItsCauseIsACollision() {
        var failure = new IllegalStateException("Transaction failed", collision());
        when(operation.get()).thenThrow(failure);

        assertThatThrownBy(() -> executor.executeWithCollisionRetry(operation)).isSameAs(failure);

        verify(operation).get();
    }

    @Test
    void shouldPropagateValidationFailureOnRetryWithoutAnotherAttempt() {
        var failure = new IllegalArgumentException("Invalid request");
        when(operation.get()).thenThrow(collision()).thenThrow(failure);

        assertThatThrownBy(() -> executor.executeWithCollisionRetry(operation)).isSameAs(failure);

        verify(operation, times(2)).get();
    }

    private IdempotencyRequestCollisionException collision() {
        return new IdempotencyRequestCollisionException("Concurrent registration", null);
    }
}
