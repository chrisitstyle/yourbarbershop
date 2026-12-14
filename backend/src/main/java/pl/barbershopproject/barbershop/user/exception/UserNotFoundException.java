package pl.barbershopproject.barbershop.user.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class UserNotFoundException extends BusinessException {

    public UserNotFoundException() {
        super("Użytkownik o podanym ID nie istnieje");
    }
}
