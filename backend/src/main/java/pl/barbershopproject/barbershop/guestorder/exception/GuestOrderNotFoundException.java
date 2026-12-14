package pl.barbershopproject.barbershop.guestorder.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class GuestOrderNotFoundException extends BusinessException {

    public GuestOrderNotFoundException(Long guestOrderId) {
        super("Nie znaleziono zamówienia gościa o ID: " + guestOrderId);
    }
}
