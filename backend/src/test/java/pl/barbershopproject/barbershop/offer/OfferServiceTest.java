package pl.barbershopproject.barbershop.offer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OfferServiceTest {

    @Mock
    private OfferRepository offerRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private OfferService offerService;

    private Offer offer;

    @BeforeEach
    void setUp() {
        offerService = new OfferService(offerRepository, eventPublisher,
                new AuditDetailsFactory(new ObjectMapper()));
        offer = OfferTestEntities.createOffer();
    }

    @Test
    void addOffer_ShouldReturnOffer() {
        OfferCreationRequestDTO creationRequest = new OfferCreationRequestDTO(
                offer.getKind(),
                offer.getCost()
        );

        when(offerRepository.save(any(Offer.class))).thenReturn(offer);

        Offer savedOffer = offerService.addOffer(creationRequest);

        assertNotNull(savedOffer);
        assertEquals(offer.getIdOffer(), savedOffer.getIdOffer());
        assertEquals(offer.getKind(), savedOffer.getKind());
        assertEquals(offer.getCost(), savedOffer.getCost());

        verify(offerRepository, times(1)).save(argThat(saved ->
                saved.getKind().equals(creationRequest.kind())
                        && saved.getCost().compareTo(creationRequest.cost()) == 0));

        verify(eventPublisher, times(1)).publishEvent(any(AuditEvent.class));
    }

    @Test
    void updatesPreserveSnapshotsAndOmittedTimes() {
        when(offerRepository.findById(1L)).thenReturn(Optional.of(offer));
        when(offerRepository.save(any(Offer.class))).thenAnswer(call -> call.getArgument(0));
        Offer created = offerService.addOffer(new OfferCreationRequestDTO("Trim", BigDecimal.TEN, BigDecimal.valueOf(35), BigDecimal.valueOf(10)));
        assertEquals(35, created.getDurationMinutes());
        assertEquals(10, created.getBufferMinutes());

        offerService.updateOffer(new OfferUpdateRequestDTO("Trim", BigDecimal.TEN, BigDecimal.valueOf(45), BigDecimal.valueOf(5)), 1L);
        BookedOffer snapshot = BookedOffer.from(offer);
        offerService.updateOffer(new OfferUpdateRequestDTO("Combo", BigDecimal.ONE), 1L);
        assertEquals(45, offer.getDurationMinutes());
        assertEquals(5, offer.getBufferMinutes());
        offerService.updateOffer(new OfferUpdateRequestDTO("Combo", BigDecimal.ONE, BigDecimal.valueOf(75), BigDecimal.valueOf(15)), 1L);
        assertEquals(45, snapshot.getDurationMinutes());
        assertEquals(5, snapshot.getBufferMinutes());
        assertEquals("Trim", snapshot.getName());
        assertEquals(BigDecimal.TEN, snapshot.getPrice());
    }

    @Test
    void getAllOffers_ShouldReturnAllOffers() {
        when(offerRepository.findAll()).thenReturn(List.of(offer));

        List<Offer> allOffersReturn = offerService.getAllOffers();

        assertNotNull(allOffersReturn);
        verify(offerRepository, times(1)).findAll();
    }

    @Test
    void getSingleOffer_ShouldReturnSingleOffer() {
        long idOffer = 1L;
        when(offerRepository.findById(idOffer)).thenReturn(Optional.of(offer));

        Offer singleOffer = offerService.getSingleOffer(idOffer);

        assertNotNull(singleOffer);
    }

    @Test
    void updateOffer_ShouldUpdateAndReturnOffer_WhenOfferExists() {
        OfferUpdateRequestDTO updateRequest = new OfferUpdateRequestDTO(
                "New Kind",
                new BigDecimal("150.0")
        );

        when(offerRepository.findById(1L)).thenReturn(Optional.of(offer));
        when(offerRepository.save(any(Offer.class))).thenReturn(offer);

        Offer savedOffer = offerService.updateOffer(updateRequest, 1L);

        assertNotNull(savedOffer);
        assertEquals("New Kind", savedOffer.getKind());
        assertEquals(new BigDecimal("150.0"), savedOffer.getCost());

        verify(offerRepository, times(1)).findById(1L);
        verify(offerRepository, times(1)).save(offer);
        verify(eventPublisher, times(1)).publishEvent(any(AuditEvent.class));
    }

    @Test
    void updateOffer_ShouldThrowException_WhenOfferDoesNotExist() {
        OfferUpdateRequestDTO updateRequest = new OfferUpdateRequestDTO(
                "New Kind",
                new BigDecimal("150.0")
        );

        when(offerRepository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(OfferNotFoundException.class, () -> offerService.updateOffer(updateRequest, 1L));

        verify(offerRepository, times(1)).findById(1L);
        verify(offerRepository, never()).save(any(Offer.class));
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void deleteOfferById_ShouldDeleteOffer_WhenOfferExists() {
        when(offerRepository.existsById(1L)).thenReturn(true);

        offerService.deleteOfferById(1L);

        verify(offerRepository, times(1)).existsById(1L);
        verify(offerRepository, times(1)).deleteById(1L);
        verify(eventPublisher, times(1)).publishEvent(any(AuditEvent.class));
    }

    @Test
    void deleteOfferById_ShouldThrowException_WhenOfferDoesNotExist() {
        when(offerRepository.existsById(1L)).thenReturn(false);

        assertThrows(OfferNotFoundException.class, () -> offerService.deleteOfferById(1L));

        verify(offerRepository, times(1)).existsById(1L);
        verify(offerRepository, never()).deleteById(1L);
        verify(eventPublisher, never()).publishEvent(any());
    }
}