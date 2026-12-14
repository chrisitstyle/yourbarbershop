package pl.barbershopproject.barbershop.payment.refund.exception;

public class LatePaymentRefundConflictException extends RuntimeException {

    public LatePaymentRefundConflictException(String message) {
        super(message);
    }
}
