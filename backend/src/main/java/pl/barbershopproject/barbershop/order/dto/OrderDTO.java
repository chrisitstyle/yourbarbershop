package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.io.Serializable;
import java.time.LocalDateTime;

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
@Schema(description = "Order details for a registered customer")
public record OrderDTO(
        @Schema(description = "Unique order ID", example = "10")
        Long idOrder,

        @Schema(description = "Customer details, or null when the order has no linked user")
        UserInOrderDTO user,

        @Schema(description = "Service details recorded at booking")
        BookedOfferDTO offer,

        @Schema(description = "Timestamp when the order was placed", example = "2027-07-20T12:00:00")
        LocalDateTime orderDate,

        @Schema(description = "Scheduled appointment time in Europe/Warsaw", example = "2027-08-17T10:00:00")
        LocalDateTime visitDate,

        @Schema(description = "Order status", example = "NOWE")
        OrderStatus orderStatus,

        @Schema(description = "Selected payment method", example = "GOTOWKA")
        PaymentMethod paymentMethod,

        @Schema(description = "Payment status", example = "NIE_WYMAGANA")
        PaymentStatus paymentStatus,
        long version
) implements Serializable {
}
