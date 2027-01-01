package pl.barbershopproject.barbershop.offer;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.*;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

import static pl.barbershopproject.barbershop.offer.validation.OfferConstraints.*;

/** Current catalogue entry. Historical bookings retain their own offer snapshots. */
@Builder
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "offer")
@Entity
@Schema(requiredProperties = {"idOffer", "kind", "cost", "durationMinutes", "bufferMinutes"})
public class Offer implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    @Schema(example = "3")
    private Long idOffer;

    @Column(nullable = false, length = MAX_KIND_LENGTH)
    @Schema(description = "Service name", example = "Strzyżenie")
    private String kind;

    @Column(nullable = false, precision = COST_PRECISION, scale = COST_SCALE)
    @Schema(description = "Price in PLN", example = "80.00")
    private BigDecimal cost;

    @Builder.Default
    @Column(nullable = false, columnDefinition = "SMALLINT")
    @Schema(description = "Service duration in minutes, excluding the buffer", example = "30")
    private int durationMinutes = DEFAULT_DURATION_MINUTES;

    @Builder.Default
    @Column(nullable = false, columnDefinition = "SMALLINT")
    @Schema(description = "Time reserved after the service, in minutes", example = "15")
    private int bufferMinutes = DEFAULT_BUFFER_MINUTES;
}
