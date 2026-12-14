package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class RefundNotAllowedException extends BusinessException {

    public RefundNotAllowedException(String message) {
        super(message);
    }

    public RefundNotAllowedException(String message, Throwable cause) {
        super(message, cause);
    }

}
