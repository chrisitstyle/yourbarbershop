package pl.barbershopproject.barbershop.appointment;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Verifies ownership, locking and batch rollback on MySQL across real transaction boundaries. */
class AppointmentSlotStoreIntegrationTest extends BaseIntegrationTest {

    private static final AppointmentSlotOwner REGISTERED = new AppointmentSlotOwner(15L, null);
    private static final AppointmentSlotOwner GUEST = new AppointmentSlotOwner(null, 15L);
    private static final LocalDateTime START = LocalDateTime.of(2027, 1, 19, 10, 0);

    @Autowired AppointmentSlotStore store;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void createOwnersWithMatchingIds() {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (15,'2026-01-01',?,'Cut',20,'NOWE')
                """, START);
        jdbc.update("""
                INSERT INTO guest_order(id_guest_order,firstname,lastname,phonenumber,order_date,visit_date,
                                        booked_offer_name,booked_offer_price,order_status)
                VALUES (15,'Jan','Kowal','500600700','2026-01-01',?,'Cut',20,'NOWE')
                """, START.plusHours(1));
    }

    @Test
    void requiresAnExistingTransactionEvenForASingleUnit() {
        assertThatThrownBy(() -> store.insert(REGISTERED, List.of(START)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(starts(REGISTERED)).isEmpty();
    }

    @Test
    void releasingAnOrderTwicePreservesTheGuestWithTheSameId() {
        LocalDateTime guestStart = START.plusDays(1);
        transactions.executeWithoutResult(tx -> {
            store.insert(REGISTERED, List.of(START));
            store.insert(GUEST, List.of(guestStart));
        });
        List<Long> originalIds = allIds();

        transactions.executeWithoutResult(tx -> store.deleteAllOwnedBy(REGISTERED));

        assertThat(starts(REGISTERED)).isEmpty();
        assertThat(starts(GUEST)).containsExactly(guestStart);
        assertThat(allIds()).containsExactly(originalIds.getLast());

        transactions.executeWithoutResult(tx -> store.deleteAllOwnedBy(REGISTERED));

        assertThat(starts(GUEST)).containsExactly(guestStart);
        assertThat(allIds()).containsExactly(originalIds.getLast());
    }

    @Test
    void replacementRemovesOnlyTheExactLocalTimeAndRetainsTheLaterUnit(@Autowired EntityManager entities) {
        // Valid in Warsaw, but inside the spring gap when the JVM runs in New York.
        var first = LocalDateTime.parse("2026-03-08T02:30:00");
        LocalDateTime later = first.plusMinutes(45);
        jdbc.update("INSERT INTO appointment_slot (visit_date, id_order) VALUES (?, 15), (?, 15)", later, first);

        List<Long> originalIds = allIds();
        assertThat(orderedUnitStarts(entities)).containsExactly(first, later);

        transactions.executeWithoutResult(tx -> store.replace(REGISTERED, List.of(later)));

        assertThat(orderedUnitStarts(entities)).containsExactly(later);
        assertThat(allIds()).containsExactly(originalIds.getLast());
    }

    private List<LocalDateTime> orderedUnitStarts(EntityManager entities) {
        return entities.createQuery("""
                select s.visitDate from AppointmentSlot s order by s.visitDate
                """, LocalDateTime.class).getResultList();
    }

    @Test
    void onlyTheBufferConflictsAndTheAdjacentGuestSurvivesRelease() {
        // Ten minutes of service followed by a five-minute buffer at 10:10.
        List<LocalDateTime> first = List.of(START, START.plusMinutes(5), START.plusMinutes(10));
        transactions.executeWithoutResult(tx -> store.insert(REGISTERED, first));

        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                store.insert(GUEST, List.of(START.plusMinutes(10), START.plusMinutes(15)))))
                .isInstanceOf(AppointmentSlotStore.UnitConflict.class);
        assertThat(starts(GUEST)).isEmpty();
        assertThat(starts(REGISTERED)).isEqualTo(first);

        List<LocalDateTime> adjacent = List.of(START.plusMinutes(15), START.plusMinutes(20));
        transactions.executeWithoutResult(tx -> store.insert(GUEST, adjacent));
        transactions.executeWithoutResult(tx -> store.deleteAllOwnedBy(REGISTERED));
        assertThat(starts(REGISTERED)).isEmpty();
        assertThat(starts(GUEST)).isEqualTo(adjacent);
    }

    @Test
    void conflictInTheMiddleOfTheBatchRollsBackAllAdditionsAndPreservesBothOwners() {
        List<LocalDateTime> original = List.of(START, START.plusMinutes(5));
        LocalDateTime conflict = START.plusMinutes(15);
        transactions.executeWithoutResult(tx -> {
            store.insert(REGISTERED, original);
            store.insert(GUEST, List.of(conflict));
        });
        List<Long> before = allIds();

        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                store.replace(REGISTERED, List.of(START.plusMinutes(10), conflict, START.plusMinutes(20)))))
                .isInstanceOf(AppointmentSlotStore.UnitConflict.class).hasCauseInstanceOf(DuplicateKeyException.class);

        assertThat(allIds()).isEqualTo(before);
        assertThat(starts(REGISTERED)).isEqualTo(original);
        assertThat(starts(GUEST)).containsExactly(conflict);
    }

    @Test
    void guestMoveKeepsSharedIdsAndTheRegisteredOrderWithTheSameId() {
        transactions.executeWithoutResult(tx -> {
            store.insert(REGISTERED, List.of(START));
            store.insert(GUEST, List.of(START.plusMinutes(5), START.plusMinutes(10), START.plusMinutes(15)));
        });
        List<Long> before = allIds();
        List<LocalDateTime> moved = List.of(START.plusMinutes(10), START.plusMinutes(15), START.plusMinutes(20));

        transactions.executeWithoutResult(tx -> store.replace(GUEST, moved));

        assertThat(starts(REGISTERED)).containsExactly(START);
        assertThat(starts(GUEST)).isEqualTo(moved);
        assertThat(allIds()).hasSize(4).startsWith(before.get(0), before.get(2), before.get(3))
                .doesNotContain(before.get(1));
        transactions.executeWithoutResult(tx -> store.deleteAllOwnedBy(GUEST));
        assertThat(allIds()).containsExactly(before.getFirst());
    }

    @Test
    void missingOrderViolatesTheForeignKeyAndRollsBackEarlierWrites() {
        var missing = new AppointmentSlotOwner(99999L, null);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
            store.insert(GUEST, List.of(START));
            store.insert(missing, List.of(START.plusMinutes(5)));
        })).isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(AppointmentSlotStore.UnitConflict.class)
                .hasStackTraceContaining("fk_slot_order");
        assertThat(allIds()).isEmpty();
    }

    @Test
    void concurrentBatchesHaveOneWinnerAndNeverSplitTheInterval() throws Exception {
        List<LocalDateTime> units = List.of(START, START.plusMinutes(5), START.plusMinutes(10));
        var ready = new CountDownLatch(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var registered = workers.submit(() -> tryInsert(REGISTERED, units, ready));
            var guest = workers.submit(() -> tryInsert(GUEST, units, ready));
            boolean registeredWon = registered.get(20, SECONDS);
            assertThat(guest.get(20, SECONDS)).isNotEqualTo(registeredWon);
            assertThat(starts(registeredWon ? REGISTERED : GUEST)).isEqualTo(units);
            assertThat(starts(registeredWon ? GUEST : REGISTERED)).isEmpty();
        }
    }

    private boolean tryInsert(AppointmentSlotOwner owner, List<LocalDateTime> units, CountDownLatch ready) {
        try {
            transactions.executeWithoutResult(tx -> {
                // Both connections must have entered their own transaction before either batch starts.
                ready.countDown();
                try {
                    assertThat(ready.await(10, SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                store.insert(owner, units);
            });
            return true;
        } catch (AppointmentSlotStore.UnitConflict conflict) {
            return false;
        }
    }

    private List<LocalDateTime> starts(AppointmentSlotOwner owner) {
        return jdbc.queryForList("""
                SELECT visit_date FROM appointment_slot
                WHERE id_order <=> ? AND id_guest_order <=> ? ORDER BY visit_date
                """, LocalDateTime.class, owner.orderId(), owner.guestOrderId());
    }

    private List<Long> allIds() {
        return jdbc.queryForList("SELECT id_appointment_slot FROM appointment_slot ORDER BY visit_date", Long.class);
    }
}
