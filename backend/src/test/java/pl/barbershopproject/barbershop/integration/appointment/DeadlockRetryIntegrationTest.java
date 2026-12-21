package pl.barbershopproject.barbershop.integration.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.dao.DataAccessException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(DeadlockRetryIntegrationTest.DatabaseWork.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeadlockRetryIntegrationTest extends BaseIntegrationTest {
    @Autowired DatabaseWork work;
    @Autowired JdbcTemplate jdbc;

    @Test
    void retriesInAFreshTransactionAfterRollbackAndNeverMoreThanOnce() {
        var attempts = new AtomicInteger();
        long id = jdbc.queryForObject("SELECT MIN(id_offer) FROM offer", Long.class);
        var before = jdbc.queryForObject("SELECT cost FROM offer WHERE id_offer=?", java.math.BigDecimal.class, id);
        work.run(id, attempts, 1, 1213);
        assertThat(attempts).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT cost FROM offer WHERE id_offer=?", java.math.BigDecimal.class, id))
                .isEqualByComparingTo(before.add(java.math.BigDecimal.ONE));
        attempts.set(0);
        assertThatThrownBy(() -> work.run(id, attempts, 5, 1213)).isInstanceOf(CannotAcquireLockException.class);
        assertThat(attempts).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT cost FROM offer WHERE id_offer=?", java.math.BigDecimal.class, id))
                .isEqualByComparingTo(before.add(java.math.BigDecimal.ONE));
        attempts.set(0);
        assertThatThrownBy(() -> work.run(id, attempts, 5, 1062)).isInstanceOf(CannotAcquireLockException.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    @Timeout(45)
    void realMysqlDeadlockRetriesOnlyTheVictimAndRollsBackItsFirstWrite() throws Exception {
        jdbc.update("INSERT INTO offer(kind,cost) VALUES ('Deadlock second row',50)");
        var ids = jdbc.queryForList("SELECT id_offer FROM offer ORDER BY id_offer LIMIT 2", Long.class);
        long first = ids.get(0), second = ids.get(1);
        var before = jdbc.queryForList("SELECT cost FROM offer WHERE id_offer IN (?,?) ORDER BY id_offer",
                java.math.BigDecimal.class, first, second);
        var barrier = new CyclicBarrier(2);
        var attemptsA = new AtomicInteger();
        var attemptsB = new AtomicInteger();
        var victims = new AtomicInteger();
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { work.lockCycle(first, second, attemptsA, victims, barrier); return null; });
            var b = workers.submit(() -> { work.lockCycle(second, first, attemptsB, victims, barrier); return null; });
            a.get(25, TimeUnit.SECONDS);
            b.get(25, TimeUnit.SECONDS);
        }
        assertThat(victims).hasValue(1);
        assertThat(java.util.List.of(attemptsA.get(), attemptsB.get())).containsExactlyInAnyOrder(1, 2);
        assertThat(jdbc.queryForList("SELECT cost FROM offer WHERE id_offer IN (?,?) ORDER BY id_offer",
                java.math.BigDecimal.class, first, second))
                .containsExactly(before.get(0).add(java.math.BigDecimal.valueOf(2)),
                        before.get(1).add(java.math.BigDecimal.valueOf(2)));
    }

    static class DatabaseWork {
        private final JdbcTemplate jdbc;
        DatabaseWork(JdbcTemplate jdbc) { this.jdbc = jdbc; }

        @RetryOnDeadlock
        @Transactional(rollbackFor = Exception.class)
        public void lockCycle(long first, long second, AtomicInteger attempts, AtomicInteger victims,
                              CyclicBarrier barrier) throws Exception {
            int attempt = attempts.incrementAndGet();
            jdbc.execute("SET SESSION innodb_lock_wait_timeout=5");
            jdbc.update("UPDATE offer SET cost=cost+1 WHERE id_offer=?", first);
            if (attempt == 1) barrier.await(10, TimeUnit.SECONDS);
            try {
                jdbc.update("UPDATE offer SET cost=cost+1 WHERE id_offer=?", second);
            } catch (DataAccessException failure) {
                for (Throwable cause=failure; cause!=null; cause=cause.getCause()) {
                    if (cause instanceof SQLException sql && sql.getErrorCode()==1213) {
                        victims.incrementAndGet();
                        break;
                    }
                }
                throw failure;
            }
        }

        @RetryOnDeadlock
        @Transactional
        public void run(long id, AtomicInteger attempts, int failFor, int code) {
            jdbc.update("UPDATE offer SET cost=cost+1 WHERE id_offer=?", id);
            if (attempts.incrementAndGet() <= failFor) {
                throw new CannotAcquireLockException("simulated database victim", new SQLException("victim", "40001", code));
            }
        }
    }
}
