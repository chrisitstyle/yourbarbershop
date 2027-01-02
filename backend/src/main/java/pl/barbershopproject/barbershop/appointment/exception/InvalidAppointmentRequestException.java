package pl.barbershopproject.barbershop.appointment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

/** A requested date, range, filter or start violates the appointment or calendar rules. */
public class InvalidAppointmentRequestException extends BusinessException {

    /**
     * @param clientMessage controlled message returned to the API client, without technical details or raw input
     */
    public InvalidAppointmentRequestException(String clientMessage) {
        super(clientMessage);
    }
}
