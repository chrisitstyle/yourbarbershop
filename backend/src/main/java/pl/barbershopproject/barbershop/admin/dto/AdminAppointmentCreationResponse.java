package pl.barbershopproject.barbershop.admin.dto;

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
@Schema(name = "CreatedAppointment",
        requiredProperties = {
                "id", "start", "end", "blockedUntil", "serviceName", "bookedPrice", "currency", "appointmentStatus",
                "paymentMethod", "paymentStatus"
        })
public record AdminAppointmentCreationResponse(
        @Schema(description = "Order type and ID, separated by a colon", example = "order:42")
        String id,
        @Schema(implementation = String.class,
                description = "Visit start in Europe/Warsaw, without an offset",
                example = SALON_LOCAL_DATE_TIME_EXAMPLE, pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss")
        LocalDateTime start,
        @Schema(implementation = String.class,
                description = "End of service in Europe/Warsaw, without an offset",
                example = "2027-08-17T15:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss")
        LocalDateTime end,
        @Schema(implementation = String.class,
                description = "End of the reserved time in Europe/Warsaw, without an offset",
                example = "2027-08-17T15:15:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss")
        LocalDateTime blockedUntil,
        @Schema(example = "Strzyżenie") String serviceName,
        @Schema(description = "Service price at booking", example = "80.00") BigDecimal bookedPrice,
        @Schema(example = "PLN") String currency,
        @Schema(example = "NOWE") OrderStatus appointmentStatus,
        @Schema(example = "GOTOWKA") PaymentMethod paymentMethod,
        @Schema(example = "NIE_WYMAGANA") PaymentStatus paymentStatus
) {}
