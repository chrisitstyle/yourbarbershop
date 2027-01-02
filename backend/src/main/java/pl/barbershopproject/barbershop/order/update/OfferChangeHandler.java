package pl.barbershopproject.barbershop.order.update;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentOfferUpdater;

import java.util.Objects;

/** Applies a catalogue selection to a locked order and its payment in the caller's transaction. */
@Component
@RequiredArgsConstructor
class OfferChangeHandler {

    private final OfferQuery offerQuery;
    private final PaymentOfferUpdater paymentOfferUpdater;

    /**
     * Keeps the booked terms when the catalogue link is unchanged, even if the offer was repriced.
     * A different ID selects a new offer even when all booked values match.
     *
     * @param order registered or guest order being edited
     * @param payment payment locked before the order
     * @param requestedOfferId selected offer ID, nullable only after the catalogue link was removed
     * @return true if a new offer and its snapshot were applied
     * @throws InvalidOrderUpdateException if the request omits an existing offer link
     * @throws OfferNotFoundException if the selected offer no longer exists
     * @throws OrderOfferChangeNotAllowedException if the payment state prevents a change
     */
    boolean applyIfChanged(OrderUpdateTarget order, Payment payment, Long requestedOfferId) {
        Offer currentOffer = order.getOffer();
        if (requestedOfferId == null && currentOffer != null) {
            throw new InvalidOrderUpdateException("Offer ID is required");
        }

        Long currentOfferId = currentOffer == null ? null : currentOffer.getIdOffer();
        if (Objects.equals(currentOfferId, requestedOfferId)) {
            return false;
        }

        Offer selectedOffer = offerQuery.getRequiredOffer(requestedOfferId);
        paymentOfferUpdater.updateAfterOfferChange(payment, selectedOffer);

        order.setOffer(selectedOffer);
        order.setBookedOffer(BookedOffer.from(selectedOffer));
        return true;
    }
}
