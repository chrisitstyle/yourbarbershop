package pl.barbershopproject.barbershop.admin.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Current state of a visit returned on creation and on replay of the creation request.
 * All times are local to the salon.
 *
 * @param id order source and identifier, separated by a colon
 * @param start appointment start
 * @param end end of the service, excluding the buffer
 * @param blockedUntil end of the reserved time, including the buffer
 * @param serviceName service name at booking
 * @param bookedPrice service price at booking
 * @param currency payment currency
 * @param appointmentStatus current order status
 * @param paymentMethod method selected for the payment
 * @param paymentStatus current payment status
 */
@Schema(name = "CreatedAppointment")
public record AdminAppointmentCreationResponse(
        String id,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime blockedUntil,
        String serviceName,
        BigDecimal bookedPrice,
        String currency,
        OrderStatus appointmentStatus,
        PaymentMethod paymentMethod,
        PaymentStatus paymentStatus
) {}
