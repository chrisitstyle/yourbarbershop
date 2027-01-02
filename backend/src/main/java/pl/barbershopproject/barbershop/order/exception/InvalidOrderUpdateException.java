package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** An update of a registered or guest order would remove data that the order must keep. */
public class InvalidOrderUpdateException extends BusinessException {

    /**
     * @param clientMessage controlled message returned to the API client, without technical details or raw input
     */
    public InvalidOrderUpdateException(String clientMessage) {
        super(clientMessage);
    }
}
