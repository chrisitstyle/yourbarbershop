package pl.barbershopproject.barbershop.audit.enums;

/**
 * enum representing all supported audit action types across the system
 */
public enum ActionType {
    // order actions
    ORDER_CREATED,
    ORDER_UPDATED,
    ORDER_DELETED,

    // guest order actions
    GUEST_ORDER_CREATED,
    GUEST_ORDER_UPDATED,
    GUEST_ORDER_DELETED,

    PAYMENT_CAPTURE_REQUIRES_REVIEW,
    LATE_REFUND_REQUESTED,
    LATE_REFUND_RECHECKED,
    LATE_REFUND_STATUS_CHANGED,
    LATE_REFUND_REVIEW_REQUIRED,

    // offer actions
    OFFER_CREATED,
    OFFER_UPDATED,
    OFFER_DELETED,

    // user actions
    USER_CREATED,
    USER_UPDATED,
    USER_DELETED
}
