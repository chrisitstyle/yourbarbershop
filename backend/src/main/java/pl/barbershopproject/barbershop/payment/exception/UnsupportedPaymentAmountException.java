package pl.barbershopproject.barbershop.payment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** The amount is outside the range supported by the selected payment method. */
public class UnsupportedPaymentAmountException extends BusinessException {

    /**
     * @param clientMessage controlled message returned to the API client, without technical details or raw input
     */
    public UnsupportedPaymentAmountException(String clientMessage) {
        super(clientMessage);
    }
}
