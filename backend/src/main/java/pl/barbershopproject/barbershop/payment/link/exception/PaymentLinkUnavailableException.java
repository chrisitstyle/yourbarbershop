package pl.barbershopproject.barbershop.payment.link.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class PaymentLinkUnavailableException extends BusinessException {
    public PaymentLinkUnavailableException(String message) {
        super(message);
    }
}
