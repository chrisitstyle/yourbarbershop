package pl.barbershopproject.barbershop.email.diagnostics;

import jakarta.mail.MessagingException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;

/** Stable diagnostic categories independent of provider messages and nested exceptions. */
enum EmailNotificationFailureType {
    RECIPIENT_UNAVAILABLE,
    MESSAGE_PREPARATION_FAILED,
    AUTHENTICATION_FAILED,
    TRANSPORT_FAILED,
    NOTIFICATION_PROCESSING_FAILED,
    NOTIFICATION_PUBLICATION_FAILED;

    /** Classifies the outer failure without accessing potentially sensitive causes. */
    static EmailNotificationFailureType classify(Exception failure) {
        if (failure instanceof MessagingException
                || failure instanceof MailPreparationException
                || failure instanceof MailParseException) {
            return MESSAGE_PREPARATION_FAILED;
        }
        if (failure instanceof MailAuthenticationException) {
            return AUTHENTICATION_FAILED;
        }
        if (failure instanceof MailException) {
            return TRANSPORT_FAILED;
        }
        return NOTIFICATION_PROCESSING_FAILED;
    }
}
