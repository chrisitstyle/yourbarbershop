package pl.barbershopproject.barbershop.payment.refund.exception;

public class LatePaymentVerificationUnavailableException extends RuntimeException {

    public LatePaymentVerificationUnavailableException() {
        super("STRIPE_VERIFICATION_UNAVAILABLE");
    }
}
