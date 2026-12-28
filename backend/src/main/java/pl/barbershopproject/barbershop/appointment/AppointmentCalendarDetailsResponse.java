package pl.barbershopproject.barbershop.appointment;

import com.fasterxml.jackson.annotation.JsonFormat;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record AppointmentCalendarDetailsResponse(
        String id, CustomerType customerType, Customer customer, String timeZone,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
        int durationMinutes, int bufferMinutes, String serviceName, BigDecimal bookedPrice,
        String currency, OrderStatus appointmentStatus, PaymentMethod paymentMethod, PaymentStatus paymentStatus,
        long version, boolean canReschedule, String restriction
) {
    public enum CustomerType { REGISTERED, GUEST }

    public record Customer(String firstName, String lastName, String phone, String email) {}
}
