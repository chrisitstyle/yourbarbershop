package pl.barbershopproject.barbershop.auth.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class InvalidCaptchaException extends BusinessException {
    public InvalidCaptchaException(String message) {
        super(message);
    }
}