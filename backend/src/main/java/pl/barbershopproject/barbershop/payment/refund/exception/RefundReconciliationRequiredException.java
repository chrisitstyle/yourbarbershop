package pl.barbershopproject.barbershop.payment.refund.exception;

public class RefundReconciliationRequiredException extends RuntimeException {

    public RefundReconciliationRequiredException(Throwable cause) {
        super("Refund outcome requires verification with Stripe", cause);
    }
}
