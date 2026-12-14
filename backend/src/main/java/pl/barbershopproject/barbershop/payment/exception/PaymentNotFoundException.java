package pl.barbershopproject.barbershop.payment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class PaymentNotFoundException extends BusinessException {

    public PaymentNotFoundException() {
        super("Payment not found");
    }

    public PaymentNotFoundException(Long paymentId) {
        super("Nie znaleziono płatności o ID: " + paymentId);
    }
}
