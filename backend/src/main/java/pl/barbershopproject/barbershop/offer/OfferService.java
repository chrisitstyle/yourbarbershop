package pl.barbershopproject.barbershop.offer;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationDTO;
import pl.barbershopproject.barbershop.offer.dto.UpdateOfferDTO;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;

import java.math.BigDecimal;
import java.util.List;

import static pl.barbershopproject.barbershop.utils.SecurityUtils.getActorEmailSafely;

@Service
@RequiredArgsConstructor
class OfferService implements OfferQuery {

    private final OfferRepository offerRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditDetailsFactory auditDetails;

    @CacheEvict(value = "offers", allEntries = true)
    public Offer addOffer(OfferCreationDTO offerCreationDTO) {
        Offer offer = Offer.builder()
                .kind(offerCreationDTO.kind())
                .cost(offerCreationDTO.cost())
                .durationMinutes(offerCreationDTO.durationMinutes() == null ? 30 : offerCreationDTO.durationMinutes().intValueExact())
                .bufferMinutes(offerCreationDTO.bufferMinutes() == null ? 0 : offerCreationDTO.bufferMinutes().intValueExact())
                .build();

        Offer savedOffer = offerRepository.save(offer);

        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.OFFER_CREATED,
                EntityType.OFFER,
                String.valueOf(savedOffer.getIdOffer()),
                auditDetails.offerCreated(savedOffer.getKind(), savedOffer.getCost())
        ));

        return savedOffer;
    }

    @Cacheable(value = "offers")
    public List<Offer> getAllOffers() {
        return offerRepository.findAll();
    }

    @Cacheable(value = "offers", key = "#idOffer")
    public Offer getSingleOffer(Long idOffer) {
        return getRequiredOffer(idOffer);
    }

    @Override
    public Offer getRequiredOffer(Long idOffer) {
        return offerRepository.findById(idOffer)
                .orElseThrow(() -> new OfferNotFoundException(idOffer));
    }

    @Override
    public Offer getOfferForAdminBooking(Long idOffer) {
        return offerRepository.findForBooking(idOffer)
                .orElseThrow(() -> new OfferNotFoundException(idOffer));
    }

    @Transactional
    @CacheEvict(value = "offers", allEntries = true)
    public Offer updateOffer(UpdateOfferDTO updatedOffer, Long idOffer) {
        Offer existingOffer = getRequiredOffer(idOffer);

        String oldKind = existingOffer.getKind();
        BigDecimal oldCost = existingOffer.getCost();

        existingOffer.setKind(updatedOffer.kind());
        existingOffer.setCost(updatedOffer.cost());
        if (updatedOffer.durationMinutes() != null) {
            existingOffer.setDurationMinutes(updatedOffer.durationMinutes().intValueExact());
        }
        if (updatedOffer.bufferMinutes() != null) {
            existingOffer.setBufferMinutes(updatedOffer.bufferMinutes().intValueExact());
        }

        Offer savedOffer = offerRepository.save(existingOffer);

        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.OFFER_UPDATED,
                EntityType.OFFER,
                String.valueOf(idOffer),
                auditDetails.offerUpdated(oldKind, updatedOffer.kind(), oldCost, updatedOffer.cost())
        ));

        return savedOffer;
    }

    @Transactional
    @CacheEvict(value = "offers", allEntries = true)
    public void deleteOfferById(Long idOffer) {
        if (!offerRepository.existsById(idOffer)) {
            throw new OfferNotFoundException(idOffer);
        }

        offerRepository.deleteById(idOffer);

        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.OFFER_DELETED,
                EntityType.OFFER,
                String.valueOf(idOffer),
                null
        ));
    }
}
