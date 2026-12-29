package pl.barbershopproject.barbershop.appointment;

import org.springframework.resilience.annotation.Retryable;
import org.springframework.resilience.retry.MethodRetryPredicate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.sql.SQLException;

/**
 * Retry only a MySQL deadlock victim, once, outside the rolled-back transaction.
 * Restricted to database operations. Never wrap a Stripe call or its orchestration.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Retryable(predicate = RetryOnDeadlock.MySqlDeadlock.class, maxRetries = 1, delay = 25)
public @interface RetryOnDeadlock {

    /** Matches MySQL error 1213 anywhere in the cause chain only after leaving the transaction. */
    class MySqlDeadlock implements MethodRetryPredicate {

        @Override
        public boolean shouldRetry(Method method, Throwable failure) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                return false;
            }
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && sql.getErrorCode() == 1213) {
                    return true;
                }
            }
            return false;
        }
    }
}
