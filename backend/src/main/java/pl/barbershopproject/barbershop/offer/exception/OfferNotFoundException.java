package pl.barbershopproject.barbershop.offer.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class OfferNotFoundException extends BusinessException {

    public OfferNotFoundException(Long offerId) {
        super("Oferta o ID: " + offerId + " nie istnieje");
    }
}
