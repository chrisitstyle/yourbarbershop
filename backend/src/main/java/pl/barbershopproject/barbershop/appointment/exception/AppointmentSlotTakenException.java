package pl.barbershopproject.barbershop.appointment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

import java.time.LocalDateTime;

/** A required five-minute unit is already occupied, possibly only within the service buffer. */
public class AppointmentSlotTakenException extends BusinessException {

    /**
     * Identifies the conflicting request by its visit start.
     *
     * @param visitDate requested salon-local start, which can precede the conflicting unit
     */
    public AppointmentSlotTakenException(LocalDateTime visitDate) {
        super("Termin " + visitDate + " jest już zajęty");
    }
}
