package pl.barbershopproject.barbershop.payment.refund.exception;

public class RefundAlreadySubmittedException extends RuntimeException {

    public RefundAlreadySubmittedException() {
        super("Refund has already been submitted");
    }
}
