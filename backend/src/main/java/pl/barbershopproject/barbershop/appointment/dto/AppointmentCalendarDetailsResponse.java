package pl.barbershopproject.barbershop.appointment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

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
public record AppointmentCalendarDetailsResponse(
        String id, CustomerType customerType, Customer customer, String timeZone,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
        int durationMinutes, int bufferMinutes, String serviceName, BigDecimal bookedPrice,
        String currency, OrderStatus appointmentStatus, PaymentMethod paymentMethod, PaymentStatus paymentStatus,
        long version, boolean canReschedule, String restriction
) {
    /** Distinguishes orders whose numeric IDs may coincide. */
    public enum CustomerType {
        /** Registered order, even when the account link is missing. */
        REGISTERED,
        /** Order placed for a guest. */
        GUEST
    }

    /**
     * Contact data for the details view only. Missing values are returned as null.
     *
     * @param firstName customer's given name
     * @param lastName customer's surname
     * @param phone guest phone number
     * @param email contact email address
     */
    public record Customer(
            String firstName,
            String lastName,
            String phone,
            @Schema(maxLength = MAX_EMAIL_LENGTH) String email
    ) {
    }
}
