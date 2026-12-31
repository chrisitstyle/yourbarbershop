package pl.barbershopproject.barbershop.admin;

/** Selects the customer fields required for an administrator booking. */
public enum AdminAppointmentCustomerType {

    /** Reference an existing user account. */
    REGISTERED,

    /** Supply contact details without an account. */
    GUEST
}
