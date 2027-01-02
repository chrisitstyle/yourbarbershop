package pl.barbershopproject.barbershop.appointment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** The requested registered or guest appointment does not exist. */
public class AppointmentNotFoundException extends BusinessException {

    /** Uses one message for both order types, so it does not repeat the requested identifier. */
    public AppointmentNotFoundException() {
        super("Appointment not found");
    }
}
