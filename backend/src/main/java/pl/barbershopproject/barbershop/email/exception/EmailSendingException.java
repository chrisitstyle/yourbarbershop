package pl.barbershopproject.barbershop.email.exception;

import org.springframework.mail.MailException;
import pl.barbershopproject.barbershop.exception.BusinessException;

/** The mail transport failed to confirm submission of an administrative message. */
public final class EmailSendingException extends BusinessException {

    /** Retains the transport cause internally and exposes only a fixed public message. */
    public EmailSendingException(MailException cause) {
        super("Nie udało się wysłać wiadomości e-mail.", cause);
    }
}
