package pl.barbershopproject.barbershop.payment.link.exception;

public class PaymentLinkUnavailableException extends RuntimeException {
    public PaymentLinkUnavailableException(String message) {
        super(message);
    }
}
