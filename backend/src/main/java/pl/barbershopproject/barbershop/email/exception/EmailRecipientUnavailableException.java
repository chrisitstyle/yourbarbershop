package pl.barbershopproject.barbershop.email.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** An administrative message cannot be sent to a missing or blocked recipient. */
public final class EmailRecipientUnavailableException extends BusinessException {

    /** Creates a client-safe rejection without including the address. */
    public EmailRecipientUnavailableException() {
        super("Nie można wysłać wiadomości na ten adres e-mail.");
    }
}
