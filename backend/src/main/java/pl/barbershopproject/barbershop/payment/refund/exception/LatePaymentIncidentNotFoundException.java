package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class LatePaymentIncidentNotFoundException extends BusinessException {

    public LatePaymentIncidentNotFoundException() {
        super("Late payment incident not found");
    }
}
