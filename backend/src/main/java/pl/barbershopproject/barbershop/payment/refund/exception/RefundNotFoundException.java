package pl.barbershopproject.barbershop.payment.refund.exception;

public class RefundNotFoundException extends RuntimeException {

    public RefundNotFoundException() {
        super("Refund not found");
    }
}
