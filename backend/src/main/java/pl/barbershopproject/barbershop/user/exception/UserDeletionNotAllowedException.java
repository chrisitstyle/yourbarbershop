package pl.barbershopproject.barbershop.user.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** A dependent record prevents physical deletion of the account. */
public class UserDeletionNotAllowedException extends BusinessException {

    public UserDeletionNotAllowedException(String message) {
        super(message);
    }
}
