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
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;

import java.math.BigDecimal;
import java.util.List;

import static pl.barbershopproject.barbershop.offer.validation.OfferConstraints.*;
import static pl.barbershopproject.barbershop.utils.SecurityUtils.getActorEmailSafely;

@Service
@RequiredArgsConstructor
class OfferService implements OfferQuery {

    private final OfferRepository offerRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditDetailsFactory auditDetails;

    /** Creates a validated offer, applying catalogue defaults to omitted timing fields. */
    @CacheEvict(value = "offers", allEntries = true)
    public Offer addOffer(OfferCreationRequestDTO creationRequest) {
        Offer offer = Offer.builder()
                .kind(creationRequest.kind())
                .cost(creationRequest.cost())
                .durationMinutes(creationRequest.durationMinutes() == null
                        ? DEFAULT_DURATION_MINUTES : creationRequest.durationMinutes().intValueExact())
                .bufferMinutes(creationRequest.bufferMinutes() == null
                        ? DEFAULT_BUFFER_MINUTES : creationRequest.bufferMinutes().intValueExact())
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

    /** Updates only the catalogue entry, retaining omitted timing fields. */
    @Transactional
    @CacheEvict(value = "offers", allEntries = true)
    public Offer updateOffer(OfferUpdateRequestDTO updateRequest, Long idOffer) {
        Offer existingOffer = getRequiredOffer(idOffer);

        String oldKind = existingOffer.getKind();
        BigDecimal oldCost = existingOffer.getCost();

        existingOffer.setKind(updateRequest.kind());
        existingOffer.setCost(updateRequest.cost());
        if (updateRequest.durationMinutes() != null) {
            existingOffer.setDurationMinutes(updateRequest.durationMinutes().intValueExact());
        }
        if (updateRequest.bufferMinutes() != null) {
            existingOffer.setBufferMinutes(updateRequest.bufferMinutes().intValueExact());
        }

        Offer savedOffer = offerRepository.save(existingOffer);

        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.OFFER_UPDATED,
                EntityType.OFFER,
                String.valueOf(idOffer),
                auditDetails.offerUpdated(oldKind, updateRequest.kind(), oldCost, updateRequest.cost())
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
