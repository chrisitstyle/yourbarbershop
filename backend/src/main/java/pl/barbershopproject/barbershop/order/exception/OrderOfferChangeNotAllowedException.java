package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/**
 * Thrown when an offer assigned to an existing order cannot be changed
 * because of the current payment state.
 */
public class OrderOfferChangeNotAllowedException extends BusinessException {

    public OrderOfferChangeNotAllowedException(String message) {
        super(message);
    }
}
