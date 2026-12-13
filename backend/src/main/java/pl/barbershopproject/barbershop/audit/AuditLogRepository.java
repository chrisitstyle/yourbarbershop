package pl.barbershopproject.barbershop.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * repository interface for managing system audit log database operations
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    @org.springframework.data.jpa.repository.Query(value = """
            SELECT COUNT(*) FROM audit_logs WHERE entity_type=:type AND entity_id=:reservation
              AND action='LATE_REFUND_STATUS_CHANGED' AND details->>'$.incidentId'=:incident
              AND details->>'$.result'='SUCCEEDED'
            """, nativeQuery = true)
    long countConfirmedLateRefunds(String type, String reservation, String incident);

    /**
     * finds all audit logs ordered by timestamp in descending order
     *
     * @return list of audit log entities sorted newest first
     */
    List<AuditLog> findAllByOrderByTimestampDesc();
}
