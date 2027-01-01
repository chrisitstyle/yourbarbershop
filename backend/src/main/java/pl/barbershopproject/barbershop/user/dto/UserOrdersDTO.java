package pl.barbershopproject.barbershop.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

@Schema(description = "Summary of an order associated with a user profile")
public record UserOrdersDTO(
        @Schema(description = "Unique order ID", example = "10")
        Long idOrder,

        @Schema(description = "Service details recorded at booking")
        BookedOfferDTO offer,

        @Schema(description = "Timestamp when the order was placed", example = "2027-07-20T12:00:00")
        LocalDateTime orderDate,

        @Schema(description = "Scheduled appointment time in Europe/Warsaw", example = "2027-08-17T10:00:00")
        LocalDateTime visitDate,

        @Schema(description = "Order status", example = "NOWE")
        OrderStatus orderStatus,

        @Schema(description = "Payment method", example = "KARTA_ONLINE")
        PaymentMethod paymentMethod,

        @Schema(description = "Payment status", example = "OPLACONA")
        PaymentStatus paymentStatus
) {
}