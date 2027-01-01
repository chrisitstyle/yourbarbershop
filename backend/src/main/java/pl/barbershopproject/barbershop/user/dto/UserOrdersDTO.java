package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

@Schema(description = "Summary of an order associated with a user profile",
        requiredProperties = {
                "idOrder", "offer", "orderDate", "visitDate", "orderStatus", "paymentMethod", "paymentStatus"
        })
public record UserOrdersDTO(
        @Schema(description = "Unique order ID", example = "10")
        Long idOrder,

        @Schema(description = "Service details recorded at booking")
        BookedOfferDTO offer,

        @Schema(implementation = String.class,
                description = "Timestamp when the order was placed in Europe/Warsaw, without an offset",
                example = "2027-07-20T12:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime orderDate,

        @Schema(implementation = String.class,
                description = "Scheduled appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-17T10:00:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime visitDate,

        @Schema(description = "Order status", example = "NOWE")
        OrderStatus orderStatus,

        @Schema(description = "Payment method, or null when no payment exists",
                example = "KARTA_ONLINE", nullable = true)
        PaymentMethod paymentMethod,

        @Schema(description = "Payment status, or null when no payment exists",
                example = "OPLACONA", nullable = true)
        PaymentStatus paymentStatus
) {
}