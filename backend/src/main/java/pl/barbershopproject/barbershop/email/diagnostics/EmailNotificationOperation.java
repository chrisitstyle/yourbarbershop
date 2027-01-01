package pl.barbershopproject.barbershop.email.diagnostics;

/** Closed set of mail operations, independent of failure categories and business identifiers. */
public enum EmailNotificationOperation {
    SEND_ADMIN,
    SEND_HTML,
    REGISTRATION,
    PASSWORD_RESET,
    CONFIRM_ORDER,
    RESCHEDULE,
    PAYMENT_LINK,
    CONFIRM_REFUND,
    PUBLISH_REFUND
}
