package pl.barbershopproject.barbershop.integration.error;

import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Waits until the audit events of the current test are saved. The application saves entries asynchronously after the
 * commit, so a received response does not guarantee that its entry already exists. Without waiting, a late entry of an
 * earlier booking looks like an effect of the request under test, and an unwanted entry can be missed.
 *
 * <p>A test creates the awaiter before its first request and waits before each comparison of the database state and
 * after the test, because the next test reuses the same tables and identifiers.</p>
 */
final class AuditLogAwaiter {

    private final JdbcTemplate jdbc;
    private final DomainEventRecorder eventRecorder;
    private final long lastEarlierEntryId;

    /**
     * @param eventRecorder recorder already registered in the application context
     */
    AuditLogAwaiter(JdbcTemplate jdbc, DomainEventRecorder eventRecorder) {
        this.jdbc = jdbc;
        this.eventRecorder = eventRecorder;
        this.lastEarlierEntryId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM audit_logs", Long.class));
    }

    /**
     * Waits until each committed audit event has its own entry. Identical events need as many entries as there are
     * events. Events of a rolled back transaction are not awaited, because the application does not save them.
     *
     * @return awaited audit events in commit order
     */
    List<AuditEvent> awaitCommittedEntries() {
        List<AuditEvent> committedEvents = eventRecorder.committedEvents().stream()
                .filter(AuditEvent.class::isInstance)
                .map(AuditEvent.class::cast)
                .toList();
        Map<AuditEvent, Long> expectedEntries = committedEvents.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

        await().untilAsserted(() -> assertThat(expectedEntries).allSatisfy((event, expectedCount) ->
                assertThat(countEntries(event)).as("Entries of %s", event).isEqualTo(expectedCount)));
        return committedEvents;
    }

    private Long countEntries(AuditEvent event) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE id > ? AND actor_email = COALESCE(?, 'SYSTEM') AND action = ? AND entity_type = ?
                  AND entity_id <=> ? AND details <=> CAST(? AS JSON)
                """, Long.class, lastEarlierEntryId, event.actorEmail(), event.action().name(),
                event.entityType().name(), event.entityId(), event.detailsJson());
    }
}
