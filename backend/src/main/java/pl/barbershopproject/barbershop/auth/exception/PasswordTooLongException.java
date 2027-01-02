package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

import static pl.barbershopproject.barbershop.validation.PasswordConstraints.MAX_PASSWORD_BYTES;

/** A new password is longer than BCrypt can hash. The message never contains the password or its length. */
public class PasswordTooLongException extends BusinessException {

    public PasswordTooLongException() {
        super("Hasło nie może przekraczać " + MAX_PASSWORD_BYTES + " bajtów w kodowaniu UTF-8");
    }
}
