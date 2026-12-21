package pl.barbershopproject.barbershop.offer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

@Schema(description = "Payload for creating a new service offer in the barbershop catalog")
public record OfferCreationDTO(
        @Schema(description = "Name/type of the barber service", example = "Strzyżenie męskie + Broda")
        @NotBlank(message = "Rodzaj jest wymagany")
        String kind,

        @Schema(description = "Cost of the service in PLN", example = "120.00")
        @NotNull(message = "Cena jest wymagana")
        @DecimalMin(value = "0.01", message = "Cena musi byc wieksza niz 0")
        BigDecimal cost,

        @Schema(description = "Customer service time in minutes, in increments of five", type = "integer", example = "35", multipleOf = 5)
        @Min(5) @Max(180) @FiveMinuteStep
        BigDecimal durationMinutes,

        @Schema(description = "Technical buffer in minutes, in increments of five", type = "integer", example = "10", multipleOf = 5)
        @Min(0) @Max(30) @FiveMinuteStep
        BigDecimal bufferMinutes
) {
    public OfferCreationDTO(String kind, BigDecimal cost) {
        this(kind, cost, null, null);
    }
}
