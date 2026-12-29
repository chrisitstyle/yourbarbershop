package pl.barbershopproject.barbershop.appointment.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDate;

/**
 * Administrator filters for visits overlapping a half-open range of salon dates.
 *
 * @param from first included day
 * @param to first excluded day
 * @param query optional name, email or guest phone search
 * @param includeCancelled whether to include cancelled visits, defaulting to false
 * @param appointmentStatus optional order status
 * @param paymentStatus optional payment status or MISSING for an absent status
 * @param paymentMethod optional payment method or MISSING for an absent method
 * @param serviceName optional exact service name recorded at booking
 */
public record AppointmentCalendarSearchRequest(
        @NotNull LocalDate from, @NotNull LocalDate to,
        @Size(max = 128) String query, Boolean includeCancelled, OrderStatus appointmentStatus,
        @Size(max = 32) String paymentStatus, @Size(max = 32) String paymentMethod,
        @Size(max = 255) String serviceName
) {

    /** Only an explicit true includes cancelled appointments when the filter is optional. */
    public AppointmentCalendarSearchRequest {
        includeCancelled = Boolean.TRUE.equals(includeCancelled);
    }
}
