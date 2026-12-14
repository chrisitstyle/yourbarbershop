package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class InvalidPasswordTokenException extends BusinessException {
    public InvalidPasswordTokenException(String message) {
        super(message);
    }
}
