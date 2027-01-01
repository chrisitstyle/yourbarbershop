package pl.barbershopproject.barbershop.email.diagnostics;

import java.util.Objects;

/**
 * Immutable diagnostic metadata, excluding message content and recipient information.
 *
 * @param operation mail operation being attempted
 * @param paymentId local payment identifier for payment links, if available
 * @param refundId local refund identifier for publication or confirmation, if available
 */
record EmailNotificationContext(EmailNotificationOperation operation, Long paymentId, Long refundId) {

    EmailNotificationContext {
        Objects.requireNonNull(operation, "operation");
    }

    EmailNotificationContext(EmailNotificationOperation operation) {
        this(operation, null, null);
    }

    /** Formats only the identifiers present for this operation. */
    String operationDetails() {
        StringBuilder details = new StringBuilder(operation.name());
        if (paymentId != null) {
            details.append(" paymentId=").append(paymentId);
        }
        if (refundId != null) {
            details.append(" refundId=").append(refundId);
        }
        return details.toString();
    }
}
