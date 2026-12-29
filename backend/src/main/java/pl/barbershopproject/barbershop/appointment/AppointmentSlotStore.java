package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Persists five-minute units on the connection bound to the caller's order transaction.
 * Batch failures must escape the transaction so earlier writes roll back with the order.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class AppointmentSlotStore {

    private static final String OWNER_PREDICATE = "(id_order = ? OR id_guest_order = ?)";
    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final Pattern VISIT_DATE_KEY = Pattern.compile("\\buq_appointment_slot_visit_date\\b");

    private final JdbcTemplate jdbcTemplate;

    /** Only a duplicate on the unique unit timestamp index signals a time collision. */
    static final class UnitConflict extends DuplicateKeyException {
        private UnitConflict(DuplicateKeyException cause) {
            super("Duplicate appointment slot timestamp", cause);
        }
    }

    /**
     * Inserts the owner's new unit starts in the supplied chronological order as one batch.
     * @throws UnitConflict if a timestamp is already occupied
     * @throws DuplicateKeyException for any other duplicate key
     */
    void insert(AppointmentSlotOwner owner, List<LocalDateTime> starts) {
        try {
            batchUpdate("INSERT INTO appointment_slot (visit_date, id_order, id_guest_order) VALUES (?, ?, ?)",
                    owner, starts);
        } catch (DuplicateKeyException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql
                    && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY && sql.getMessage() != null
                    && VISIT_DATE_KEY.matcher(sql.getMessage()).find()) {
                throw new UnitConflict(failure);
            }
            throw failure;
        }
    }

    /**
     * Locks owned rows after the caller has locked the payment and order. Shared rows retain
     * their IDs. Insert additions before deleting obsolete rows to preserve lock ordering.
     *
     * @param owner order whose units are being replaced
     * @param requiredStarts complete chronological list of target units, never modified
     * @throws UnitConflict if another owner holds a required unit
     */
    void replace(AppointmentSlotOwner owner, List<LocalDateTime> requiredStarts) {
        Set<LocalDateTime> ownedStarts = lockOwnedStarts(owner);
        List<LocalDateTime> startsToInsert = requiredStarts.stream().filter(start -> !ownedStarts.contains(start)).toList();
        Set<LocalDateTime> startsToDelete = new HashSet<>(ownedStarts);
        startsToDelete.removeAll(requiredStarts);

        insert(owner, startsToInsert);
        batchUpdate("DELETE FROM appointment_slot WHERE visit_date = ? AND " + OWNER_PREDICATE, owner, startsToDelete);
    }

    /** Deletes all units of the given order, leaving the other order type with the same ID intact. */
    void deleteAllOwnedBy(AppointmentSlotOwner owner) {
        jdbcTemplate.update("DELETE FROM appointment_slot WHERE " + OWNER_PREDICATE, owner.orderId(), owner.guestOrderId());
    }

    private Set<LocalDateTime> lockOwnedStarts(AppointmentSlotOwner owner) {
        return new HashSet<>(jdbcTemplate.query(
                "SELECT visit_date FROM appointment_slot WHERE " + OWNER_PREDICATE + " FOR UPDATE",
                (rs, row) -> rs.getObject(1, LocalDateTime.class), owner.orderId(), owner.guestOrderId()));
    }

    private void batchUpdate(String sql, AppointmentSlotOwner owner, Collection<LocalDateTime> starts) {
        if (starts.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(sql, starts, starts.size(), (statement, start) -> {
            statement.setObject(1, start);
            statement.setObject(2, owner.orderId());
            statement.setObject(3, owner.guestOrderId());
        });
    }
}
