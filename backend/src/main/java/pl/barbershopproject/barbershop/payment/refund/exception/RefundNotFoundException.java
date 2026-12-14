package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class RefundNotFoundException extends BusinessException {

    public RefundNotFoundException() {
        super("Refund not found");
    }

    public RefundNotFoundException(Long refundId) {
        super("Zwrot o ID: " + refundId + " nie istnieje");
    }
}
