package pl.barbershopproject.barbershop.payment.refund.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** A page, page size or reservation filter of the refund history is out of range. */
public class InvalidRefundHistoryRequestException extends BusinessException {

    /**
     * @param clientMessage controlled message returned to the API client, without technical details or raw input
     */
    public InvalidRefundHistoryRequestException(String clientMessage) {
        super(clientMessage);
    }
}
