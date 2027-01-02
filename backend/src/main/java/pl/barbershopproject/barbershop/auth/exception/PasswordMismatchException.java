package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** The new password and its confirmation are different. */
public class PasswordMismatchException extends BusinessException {

    public PasswordMismatchException() {
        super("Hasła nie są takie same.");
    }
}
