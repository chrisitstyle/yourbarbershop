package pl.barbershopproject.barbershop.ordercreation;

/**
 * Identifies how a new appointment is booked. Both channels support registered customers
 * and guests. The caller selects the channel independently of the audit actor's email.
 */
public enum BookingChannel {

    /** Public self-service booking with a regular offer lookup and quarter-hour starts. */
    CUSTOMER,

    /** Staff booking with a shared offer lock and five-minute starts. */
    ADMIN
}
