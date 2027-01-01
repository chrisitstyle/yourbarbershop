package pl.barbershopproject.barbershop.appointment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_EXAMPLE;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * Administrator view of one appointment, including the original service and current eligibility.
 *
 * @param id calendar ID combining the order type and its numeric key
 * @param customerType source of the order and customer details
 * @param customer contact details available for this visit
 * @param timeZone salon time zone ID
 * @param start salon-local visit start
 * @param end end of service, excluding the buffer
 * @param durationMinutes booked service duration
 * @param bufferMinutes additional time reserved after the service
 * @param serviceName service name recorded at booking
 * @param bookedPrice original service price
 * @param currency currency code for the booked price
 * @param appointmentStatus current order status
 * @param paymentMethod payment method, or null when unavailable
 * @param paymentStatus payment status, or null when unavailable
 * @param version order version observed by the calendar
 * @param canReschedule whether this visit is eligible for a move
 * @param restriction reason code preventing a move, or null if eligible
 */
@Schema(requiredProperties = {
        "id", "customerType", "customer", "timeZone", "start", "end", "durationMinutes", "bufferMinutes",
        "serviceName", "bookedPrice", "currency", "appointmentStatus", "paymentMethod", "paymentStatus",
        "version", "canReschedule", "restriction"
})
public record AppointmentCalendarDetailsResponse(
        String id,
        CustomerType customerType,
        AppointmentCalendarCustomerResponseDTO customer,
        String timeZone,
        @Schema(implementation = String.class,
                description = "Visit start in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss")
        LocalDateTime start,
        @Schema(implementation = String.class,
                description = "End of service in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss")
        LocalDateTime end,
        int durationMinutes,
        int bufferMinutes,
        String serviceName,
        BigDecimal bookedPrice,
        String currency,
        OrderStatus appointmentStatus,
        @Schema(description = "Payment method, or null when no payment exists", nullable = true)
        PaymentMethod paymentMethod,
        @Schema(description = "Payment status, or null when no payment exists", nullable = true)
        PaymentStatus paymentStatus,
        long version,
        boolean canReschedule,
        @Schema(description = "Reason code preventing a move, or null if eligible", nullable = true)
        String restriction
) {
    /** Distinguishes orders whose numeric IDs may coincide. */
    public enum CustomerType {
        /** Registered order, even when the account link is missing. */
        REGISTERED,
        /** Order placed for a guest. */
        GUEST
    }
}
