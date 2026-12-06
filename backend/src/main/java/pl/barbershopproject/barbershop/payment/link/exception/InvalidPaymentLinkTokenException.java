package pl.barbershopproject.barbershop.payment.link.exception;

public class InvalidPaymentLinkTokenException extends RuntimeException {

    public InvalidPaymentLinkTokenException(String message) {
        super(message);
    }
}
