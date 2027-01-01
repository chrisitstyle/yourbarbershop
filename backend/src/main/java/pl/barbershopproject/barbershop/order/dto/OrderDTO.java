package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.io.Serializable;
import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * Administrative view of a registered order, including orders without a linked account.
 *
 * @param idOrder order identifier
 * @param user customer summary, or {@code null} when no account is linked
 * @param offer booked service snapshot with an optional catalogue identifier
 * @param orderDate salon-local time the order was placed
 * @param visitDate salon-local start of the visit
 * @param orderStatus current appointment status
 * @param paymentMethod payment method, or {@code null} if there is no payment
 * @param paymentStatus payment status, or {@code null} if there is no payment
 * @param version current order version
 */
@Schema(description = "Order details for a registered customer",
        requiredProperties = {
                "idOrder", "user", "offer", "orderDate", "visitDate", "orderStatus", "paymentMethod", "paymentStatus",
                "version"
        })
public record OrderDTO(
        @Schema(description = "Unique order ID", example = "10")
        Long idOrder,

        @Schema(description = "Customer details, or null when the order has no linked user")
        UserInOrderDTO user,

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

        @Schema(description = "Selected payment method, or null when no payment exists",
                example = "GOTOWKA", nullable = true)
        PaymentMethod paymentMethod,

        @Schema(description = "Payment status, or null when no payment exists",
                example = "NIE_WYMAGANA", nullable = true)
        PaymentStatus paymentStatus,
        @Schema(description = "Order version. Send it as expectedVersion when changing the order", example = "0")
        long version
) implements Serializable {
}
