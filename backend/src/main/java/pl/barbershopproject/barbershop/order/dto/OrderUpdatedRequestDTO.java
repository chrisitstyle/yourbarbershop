package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

@Schema(description = "Order update for a registered customer")
public record OrderUpdatedRequestDTO(
        @Schema(description = "ID of the service offer. Required while the order has a catalogue offer. "
                + "Null or omitted only if that offer was deleted",
                example = "2", nullable = true)
        Long idOffer,

        @Schema(implementation = String.class,
                description = "New appointment time in Europe/Warsaw, without an offset",
                example = "2027-08-18T11:30:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        @NotNull(message = "Data wizyty jest wymagana")
        LocalDateTime visitDate,

        @Schema(description = "Updated order status. Null or omitted keeps the current value",
                example = "ZREALIZOWANE", nullable = true)
        OrderStatus orderStatus,
        @Schema(description = "Version of the order read before the change. An outdated version returns 409",
                example = "0")
        @NotNull Long expectedVersion
) {
}
