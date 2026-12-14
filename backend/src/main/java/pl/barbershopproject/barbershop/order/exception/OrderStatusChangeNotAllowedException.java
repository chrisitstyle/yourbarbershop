package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/**
 * Thrown when an order status transition is not allowed because
 * of the current payment state.
 */
public class OrderStatusChangeNotAllowedException extends BusinessException {

    public OrderStatusChangeNotAllowedException(String message) {
        super(message);
    }
}
