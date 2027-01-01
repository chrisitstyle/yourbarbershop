package pl.barbershopproject.barbershop.user.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;
import pl.barbershopproject.barbershop.user.Role;

import java.util.List;

/** Reports a role that does not exist. The message lists the available roles instead of the rejected value. */
public class InvalidRoleException extends BusinessException {

    public InvalidRoleException() {
        super("Dostępne role: " + List.of(Role.values()));
    }
}
