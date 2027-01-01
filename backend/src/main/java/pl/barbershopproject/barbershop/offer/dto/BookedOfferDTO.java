package pl.barbershopproject.barbershop.offer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Represents offer details displayed as part of an existing order.
 *
 * <p>The identifier refers to the offer currently assigned to the order,
 * while the name, price and timing come from the historical snapshot captured
 * when the offer was booked.</p>
 *
 * @param idOffer identifier of the offer assigned to the order
 * @param kind historical name of the booked offer
 * @param cost historical price of the booked offer
 * @param durationMinutes historical customer service time
 * @param bufferMinutes historical technical buffer
 */
@Schema(description = "Historical details of the offer booked for an order",
        requiredProperties = {"idOffer", "kind", "cost", "durationMinutes", "bufferMinutes", "totalMinutes"})
public record BookedOfferDTO(

        @Schema(description = "Offer identifier, or null if the offer was deleted", example = "1", nullable = true)
        Long idOffer,

        @Schema(description = "Booked offer name", example = "Strzyżenie")
        String kind,

        @Schema(description = "Booked offer price", example = "80.00")
        BigDecimal cost,
        @Schema(description = "Booked service duration in minutes", example = "30")
        int durationMinutes,
        @Schema(description = "Booked time reserved after the service, in minutes", example = "15")
        int bufferMinutes

) implements Serializable {
    /** Retains the snapshot even if the linked catalogue entry was deleted. */
    public static BookedOfferDTO from(Offer offer, BookedOffer snapshot) {
        return new BookedOfferDTO(offer == null ? null : offer.getIdOffer(), snapshot.getName(),
                snapshot.getPrice(), snapshot.getDurationMinutes(), snapshot.getBufferMinutes());
    }

    /** Returns the time occupied by this booking, including the technical buffer. */
    @Schema(description = "Total reserved time in minutes", example = "45")
    public int getTotalMinutes() {
        return durationMinutes + bufferMinutes;
    }
}
