package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class RefundAlreadyExistsException extends BusinessException {

    public RefundAlreadyExistsException() {
        super("A refund request already exists for this payment");
    }
}
