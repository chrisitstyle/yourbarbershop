package pl.barbershopproject.barbershop.idempotency.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class IdempotencyRequestNotFoundException extends BusinessException {

    public IdempotencyRequestNotFoundException(Long requestId) {
        super("Nie znaleziono żądania idempotentnego o ID: " + requestId);
    }
}
