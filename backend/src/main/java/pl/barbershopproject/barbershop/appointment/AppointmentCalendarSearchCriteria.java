package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.utils.OrderStatus;

/**
 * Validated calendar filters. The time range is supplied separately and shared with the service-name query.
 * A null filter imposes no condition. For payments, {@link #MISSING_PAYMENT_VALUE} selects a missing value.
 *
 * @param searchText optional customer name, email or guest phone fragment
 * @param includeCancelled whether cancelled appointments may appear in the results
 * @param appointmentStatus optional order status
 * @param paymentStatus optional payment status name or missing-value marker
 * @param paymentMethod optional payment method name or missing-value marker
 * @param serviceName optional exact service name recorded at booking
 */
record AppointmentCalendarSearchCriteria(
        String searchText, boolean includeCancelled, OrderStatus appointmentStatus,
        String paymentStatus, String paymentMethod, String serviceName
) {
    static final String MISSING_PAYMENT_VALUE = "MISSING";
    static final AppointmentCalendarSearchCriteria DEFAULT =
            new AppointmentCalendarSearchCriteria(null, false, null, null, null, null);
}
