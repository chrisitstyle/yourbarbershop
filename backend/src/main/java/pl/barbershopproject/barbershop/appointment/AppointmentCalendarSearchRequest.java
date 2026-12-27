package pl.barbershopproject.barbershop.appointment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDate;

public record AppointmentCalendarSearchRequest(
        @NotNull LocalDate from, @NotNull LocalDate to,
        @Size(max = 128) String query, Boolean includeCancelled, OrderStatus appointmentStatus,
        @Size(max = 32) String paymentStatus, @Size(max = 32) String paymentMethod,
        @Size(max = 255) String serviceName
) {
    public AppointmentCalendarSearchRequest {
        includeCancelled = Boolean.TRUE.equals(includeCancelled);
    }

    void validateFilters() {
        validatePaymentFilter(PaymentStatus.class, paymentStatus);
        validatePaymentFilter(PaymentMethod.class, paymentMethod);
        if (appointmentStatus == OrderStatus.ANULOWANE && !includeCancelled) {
            throw new IllegalArgumentException("Invalid calendar filters");
        }
    }

    private static <T extends Enum<T>> void validatePaymentFilter(Class<T> type, String value) {
        if (value == null || "MISSING".equals(value)) return;
        try {
            Enum.valueOf(type, value);
        } catch (IllegalArgumentException ignored) {
            throw new IllegalArgumentException("Invalid calendar filters");
        }
    }
}
