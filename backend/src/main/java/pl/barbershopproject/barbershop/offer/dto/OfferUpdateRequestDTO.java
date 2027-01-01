package pl.barbershopproject.barbershop.offer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;
import pl.barbershopproject.barbershop.validation.ValidMonetaryScale;

import java.math.BigDecimal;

import static pl.barbershopproject.barbershop.offer.validation.OfferConstraints.*;

/**
 * Updates a catalogue entry without modifying existing booking snapshots.
 * Omitted or null timing fields retain the existing values.
 *
 * @param kind nonblank service name measured in Unicode code points
 * @param cost price in PLN representable exactly in grosze
 * @param durationMinutes optional service duration in five-minute steps
 * @param bufferMinutes optional technical buffer in five-minute steps
 */
@Schema(name = "UpdateOfferDTO", description = "Payload for updating an existing service offer")
public record OfferUpdateRequestDTO(
        @Schema(description = "Service name (length measured in Unicode code points)",
                example = "Strzyżenie brody", maxLength = MAX_KIND_LENGTH)
        @NotBlank(message = "Rodzaj jest wymagany")
        @CodePointLength(max = MAX_KIND_LENGTH, message = "Rodzaj może mieć maksymalnie {max} znaków")
        String kind,

        @Schema(description = "Price in PLN, expressed in whole grosze", example = "120.00",
                minimum = MIN_COST, maximum = MAX_COST, multipleOf = 0.01)
        @NotNull(message = "Cena jest wymagana")
        @DecimalMin(value = MIN_COST, message = "Cena musi byc wieksza niz 0")
        @DecimalMax(value = MAX_COST, message = "Cena nie może przekraczać {value} PLN")
        @ValidMonetaryScale(scale = COST_SCALE, message = "Cena musi być wyrażona w pełnych groszach")
        BigDecimal cost,

        @Schema(description = "Service duration in minutes, excluding the buffer. "
                        + "Null or omitted keeps the current value",
                types = {"integer", "null"}, format = "int32", example = "35", multipleOf = TIME_STEP_MINUTES)
        @Min(MIN_DURATION_MINUTES)
        @Max(MAX_DURATION_MINUTES)
        @FiveMinuteStep
        BigDecimal durationMinutes,

        @Schema(description = "Time reserved after the service, in minutes. "
                        + "Null or omitted keeps the current value",
                types = {"integer", "null"}, format = "int32", example = "10", multipleOf = TIME_STEP_MINUTES)
        @Min(MIN_BUFFER_MINUTES)
        @Max(MAX_BUFFER_MINUTES)
        @FiveMinuteStep
        BigDecimal bufferMinutes
) {
    /** Omits both timing fields to retain the existing values. */
    public OfferUpdateRequestDTO(String kind, BigDecimal cost) {
        this(kind, cost, null, null);
    }
}
