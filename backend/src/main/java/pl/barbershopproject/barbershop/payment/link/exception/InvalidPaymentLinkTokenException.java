package pl.barbershopproject.barbershop.payment.link.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class InvalidPaymentLinkTokenException extends BusinessException {

    public InvalidPaymentLinkTokenException(String message) {
        super(message);
    }
}
