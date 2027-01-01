package pl.barbershopproject.barbershop.email.diagnostics;

import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;

/** Scopes safe mail diagnostics to a single invocation, including on reused async workers. */
@Slf4j
public final class EmailNotificationDiagnostics {

    private static final ScopedValue<EmailNotificationContext> CONTEXT = ScopedValue.newInstance();
    private static final EmailNotificationContext HTML = new EmailNotificationContext(EmailNotificationOperation.SEND_HTML);
    private static final EmailNotificationContext ADMIN = new EmailNotificationContext(EmailNotificationOperation.SEND_ADMIN);

    private EmailNotificationDiagnostics() {
    }

    /** Runs a best-effort listener without a payment or refund identifier. */
    public static void runListener(EmailNotificationOperation operation, Runnable notification) {
        runListener(new EmailNotificationContext(operation), notification);
    }

    /** Associates payment link preparation and submission with the local payment ID. */
    public static void runPaymentLink(Long paymentId, Runnable notification) {
        runListener(new EmailNotificationContext(EmailNotificationOperation.PAYMENT_LINK, paymentId, null), notification);
    }

    /** Associates a refund confirmation with the local refund ID. */
    public static void runRefundConfirmation(Long refundId, Runnable notification) {
        runListener(new EmailNotificationContext(EmailNotificationOperation.CONFIRM_REFUND, null, refundId), notification);
    }

    private static void runListener(EmailNotificationContext context, Runnable notification) {
        try {
            ScopedValue.where(CONTEXT, context).run(notification);
        } catch (RuntimeException failure) {
            // Preparation precedes transport. The default async handler would log the entire cause chain.
            logFailure(context, EmailNotificationFailureType.NOTIFICATION_PROCESSING_FAILED, failure);
        }
    }

    /** Reports a publication failure before the refund listener has been dispatched. */
    public static void logRefundPublicationFailure(Long refundId, RuntimeException failure) {
        EmailNotificationContext context = new EmailNotificationContext(
                EmailNotificationOperation.PUBLISH_REFUND, null, refundId);
        logFailure(context, EmailNotificationFailureType.NOTIFICATION_PUBLICATION_FAILED, failure);
    }

    /** Reports manual submission independently of any surrounding listener. */
    public static void logAdminFailure(MailException failure) {
        logFailure(ADMIN, EmailNotificationFailureType.classify(failure), failure);
    }

    /** Reports automatic delivery failures, defaulting to direct HTML delivery outside listeners. */
    public static void logHtmlFailure(Exception failure) {
        logFailure(CONTEXT.orElse(HTML), EmailNotificationFailureType.classify(failure), failure);
    }

    /** Reports skipped automatic delivery without exposing the address. */
    public static void logUnavailableRecipient() {
        log.warn("Email operation={} category={}", CONTEXT.orElse(HTML).operationDetails(),
                EmailNotificationFailureType.RECIPIENT_UNAVAILABLE);
    }

    private static void logFailure(EmailNotificationContext context, EmailNotificationFailureType category,
                                   Exception failure) {
        log.error("Email operation={} category={} exceptionType={}",
                context.operationDetails(), category, failure.getClass().getSimpleName());
    }
}
