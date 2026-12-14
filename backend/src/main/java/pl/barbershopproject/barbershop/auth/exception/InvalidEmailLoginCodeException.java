package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class InvalidEmailLoginCodeException extends BusinessException {
    public InvalidEmailLoginCodeException(String message) {
        super(message);
    }
}
