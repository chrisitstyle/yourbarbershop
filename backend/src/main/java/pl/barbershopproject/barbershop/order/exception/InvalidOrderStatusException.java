package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;

public class InvalidOrderStatusException extends BusinessException {

    public InvalidOrderStatusException() {
        super("Dostępne statusy zamówienia: " + List.of(OrderStatus.values()));
    }
}
