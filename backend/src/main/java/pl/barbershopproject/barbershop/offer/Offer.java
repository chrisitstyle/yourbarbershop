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
    private Long idOffer;

    @Column(nullable = false, length = MAX_KIND_LENGTH)
    private String kind;

    @Column(nullable = false, precision = COST_PRECISION, scale = COST_SCALE)
    private BigDecimal cost;

    @Builder.Default
    @Column(nullable = false, columnDefinition = "SMALLINT")
    private int durationMinutes = DEFAULT_DURATION_MINUTES;

    @Builder.Default
    @Column(nullable = false, columnDefinition = "SMALLINT")
    private int bufferMinutes = DEFAULT_BUFFER_MINUTES;
}
