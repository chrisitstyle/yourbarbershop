package pl.barbershopproject.barbershop.integration;

import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.util.function.ThrowingSupplier;

import java.util.ArrayList;
import java.util.List;

/**
 * Captures Hibernate statements on the calling thread during a synchronous request.
 * Fixture transactions and background jobs stay outside the measured scope.
 */
public final class SqlStatementRecorder implements StatementInspector {

    private static final ThreadLocal<List<String>> ACTIVE_STATEMENTS = new ThreadLocal<>();

    public record Measurement<T>(T result, List<String> statements) {
    }

    /** Returns the request result and its SQL, releasing the thread even if the request fails. */
    public static <T> Measurement<T> measure(ThrowingSupplier<T> request) throws Exception {
        if (ACTIVE_STATEMENTS.get() != null) {
            throw new IllegalStateException("A SQL measurement is already active on this thread");
        }
        List<String> statements = new ArrayList<>();
        ACTIVE_STATEMENTS.set(statements);
        try {
            return new Measurement<>(request.getWithException(), List.copyOf(statements));
        } finally {
            ACTIVE_STATEMENTS.remove();
        }
    }

    @Override
    public String inspect(String sql) {
        List<String> statements = ACTIVE_STATEMENTS.get();
        if (statements != null) {
            statements.add(sql);
        }
        return sql;
    }
}
