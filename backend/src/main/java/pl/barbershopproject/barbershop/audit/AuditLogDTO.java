package pl.barbershopproject.barbershop.audit;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;

import java.time.OffsetDateTime;

@Schema(description = "Audit log entry",
        requiredProperties = {"id", "timestamp", "actorEmail", "action", "entityType", "entityId", "details"})
public record AuditLogDTO(

        @Schema(description = "Unique audit log identifier", example = "1")
        Long id,

        @Schema(description = "Timestamp when the audit action occurred", example = "2027-07-27T20:15:30Z")
        OffsetDateTime timestamp,

        @Schema(description = "Email address of the user who performed the action, or SYSTEM",
                example = "admin@barbershop.pl")
        String actorEmail,

        @Schema(description = "Specific action type performed", example = "ORDER_CREATED")
        ActionType action,

        @Schema(description = "Domain entity type affected by the action", example = "ORDER")
        EntityType entityType,

        @Schema(description = "Identifier of the target entity, or null when unavailable",
                example = "42", nullable = true)
        String entityId,

        @Schema(description = "Change details as JSON encoded in a string, or null when unavailable. "
                + "For example: {\"oldStatus\":\"NOWE\", \"newStatus\":\"ZREALIZOWANE\"}", nullable = true)
        String details
) {}
