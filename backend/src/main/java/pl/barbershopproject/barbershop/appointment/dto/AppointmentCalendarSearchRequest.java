package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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
@Schema(example = """
        {"from":"2027-08-16","to":"2027-08-23","query":"Kowalski","includeCancelled":false,\
        "appointmentStatus":"NOWE","paymentStatus":"NIE_WYMAGANA","paymentMethod":"GOTOWKA"}""")
public record AppointmentCalendarSearchRequest(
        @Schema(description = "First day of the range in Europe/Warsaw, inclusive") @NotNull LocalDate from,
        @Schema(description = "Day after the range, exclusive, at most 42 days after from") @NotNull LocalDate to,
        @Schema(description = "Fragment of the customer name, email address or guest phone number", nullable = true)
        @Size(max = 128) String query,
        @Schema(description = "Defaults to false. Must be true to filter by ANULOWANE", nullable = true)
        Boolean includeCancelled,
        @Schema(description = "Omit to include all statuses", nullable = true) OrderStatus appointmentStatus,
        @Schema(description = "Payment status name, or MISSING for orders without one", nullable = true)
        @Size(max = 32) String paymentStatus,
        @Schema(description = "Payment method name, or MISSING for orders without one", nullable = true)
        @Size(max = 32) String paymentMethod,
        @Schema(description = "Exact service name recorded at booking", nullable = true)
        @Size(max = 255) String serviceName
) {

    /** Only an explicit true includes cancelled appointments when the filter is optional. */
    public AppointmentCalendarSearchRequest {
        includeCancelled = Boolean.TRUE.equals(includeCancelled);
    }
}
