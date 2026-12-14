package pl.barbershopproject.barbershop.appointment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

import java.time.LocalDateTime;

public class AppointmentSlotTakenException extends BusinessException {

    public AppointmentSlotTakenException(LocalDateTime visitDate) {
        super("Termin " + visitDate + " jest już zajęty");
    }
}
