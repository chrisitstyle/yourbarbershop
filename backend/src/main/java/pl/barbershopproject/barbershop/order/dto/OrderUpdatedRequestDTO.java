package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

@Schema(description = "Order update for a registered customer")
public record OrderUpdatedRequestDTO(
        @Schema(description = "ID of the service offer", example = "2")
        Long idOffer,

        @Schema(description = "New appointment time in Europe/Warsaw", example = "2027-08-18T11:30:00")
        @NotNull(message = "Data wizyty jest wymagana")
        LocalDateTime visitDate,

        @Schema(description = "Updated order status", example = "ZREALIZOWANE")
        OrderStatus orderStatus,
        @NotNull Long expectedVersion
) {
}
