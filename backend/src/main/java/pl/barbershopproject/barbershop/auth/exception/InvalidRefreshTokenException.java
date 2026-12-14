package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class InvalidRefreshTokenException extends BusinessException {

    public InvalidRefreshTokenException(String message) {
        super(message);
    }
}
