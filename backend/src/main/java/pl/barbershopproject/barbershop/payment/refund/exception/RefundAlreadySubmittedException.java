package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class RefundAlreadySubmittedException extends BusinessException {

    public RefundAlreadySubmittedException() {
        super("Refund has already been submitted");
    }
}
