package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class OrderDeletionNotAllowedException extends BusinessException {

    public OrderDeletionNotAllowedException() {
        super("Można usunąć tylko nieopłacone rezerwacje z płatnością na miejscu");
    }
}
