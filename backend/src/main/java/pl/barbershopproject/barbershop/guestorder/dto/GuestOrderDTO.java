package pl.barbershopproject.barbershop.guestorder.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

@Schema(description = "Guest order details",
        requiredProperties = {
                "idGuestOrder", "firstname", "lastname", "phonenumber", "email", "offer", "orderDate", "visitDate",
                "orderStatus", "paymentMethod", "paymentStatus", "version"
        })
public record GuestOrderDTO(
        @Schema(description = "Unique guest order ID", example = "15")
        Long idGuestOrder,

        @Schema(description = "Guest's first name", example = "Jan")
        String firstname,

        @Schema(description = "Guest's last name", example = "Kowalski")
        String lastname,

        @Schema(description = "Guest's phone number", example = "+48123456789")
        String phonenumber,

        @Schema(description = "Guest's email address", example = "jan.kowalski@example.com",
                maxLength = MAX_EMAIL_LENGTH, nullable = true)
        String email,

        @Schema(description = "Service details recorded at booking")
        BookedOfferDTO offer,

        @Schema(implementation = String.class,
                description = "Timestamp when the order was placed in Europe/Warsaw, without an offset",
                example = "2027-07-21T09:15:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime orderDate,

        @Schema(implementation = String.class,
                description = "Scheduled appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-17T14:30:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime visitDate,

        @Schema(description = "Order status", example = "NOWE")
        OrderStatus orderStatus,

        @Schema(description = "Selected payment method, or null when no payment exists",
                example = "KARTA_ONLINE", nullable = true)
        PaymentMethod paymentMethod,

        @Schema(description = "Payment status, or null when no payment exists",
                example = "OPLACONA", nullable = true)
        PaymentStatus paymentStatus,
        @Schema(description = "Order version. Send it as expectedVersion when changing the order", example = "0")
        long version
) {
}
