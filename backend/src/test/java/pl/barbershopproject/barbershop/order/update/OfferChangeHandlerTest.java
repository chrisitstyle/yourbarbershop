package pl.barbershopproject.barbershop.order.update;

import org.junit.jupiter.api.Test;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentOfferUpdater;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.offerBuilder;

/** Checks offer identity, preservation of booked terms and the payment guard before reassignment. */
class OfferChangeHandlerTest {

    private final OfferQuery offerQuery = mock(OfferQuery.class);
    private final PaymentOfferUpdater paymentOfferUpdater = mock(PaymentOfferUpdater.class);
    private final OfferChangeHandler handler = new OfferChangeHandler(offerQuery, paymentOfferUpdater);
    private final Payment payment = mock(Payment.class);

    private final Offer original = offerBuilder().idOffer(1L).kind("Original")
            .cost(new BigDecimal("90.00")).durationMinutes(35).bufferMinutes(10).build();
    private final BookedOffer snapshot = BookedOffer.from(original);
    private final Order order = Order.builder().offer(original).bookedOffer(snapshot).build();

    @Test
    void selectsANewOfferAfterTheOriginalWasRemoved() {
        order.setOffer(null);
        Offer replacement = offerBuilder().idOffer(2L).kind("New")
                .cost(new BigDecimal("160.00")).durationMinutes(50).bufferMinutes(5).build();

        assertOfferReplaced(replacement);
    }

    @Test
    void replacesTheOfferEvenWhenItsBookedValuesAreIdentical() {
        Offer replacement = offerBuilder().idOffer(2L).kind(original.getKind()).cost(original.getCost())
                .durationMinutes(original.getDurationMinutes()).bufferMinutes(original.getBufferMinutes()).build();

        assertOfferReplaced(replacement);
    }

    @Test
    void reselectingAnEditedCatalogueEntryKeepsTheOriginalSnapshotWithoutALookup() {
        original.setKind("Renamed");
        original.setCost(new BigDecimal("200.00"));
        original.setDurationMinutes(60);
        original.setBufferMinutes(20);

        assertThat(handler.applyIfChanged(order, payment, original.getIdOffer())).isFalse();

        assertThat(order.getOffer()).isSameAs(original);
        assertThat(order.getBookedOffer()).isSameAs(snapshot);
        verifyNoInteractions(offerQuery, paymentOfferUpdater);
    }

    @Test
    void retainsTheSnapshotWhenBothOfferIdsAreAbsent() {
        order.setOffer(null);

        assertThat(handler.applyIfChanged(order, payment, null)).isFalse();

        assertThat(order.getOffer()).isNull();
        assertThat(order.getBookedOffer()).isSameAs(snapshot);
        verifyNoInteractions(offerQuery, paymentOfferUpdater);
    }

    @Test
    void anOmittedIdCannotRemoveAnExistingOffer() {
        assertThatThrownBy(() -> handler.applyIfChanged(order, payment, null))
                .isInstanceOf(InvalidOrderUpdateException.class)
                .hasMessage("Offer ID is required");

        assertThat(order.getOffer()).isSameAs(original);
        assertThat(order.getBookedOffer()).isSameAs(snapshot);
        verifyNoInteractions(offerQuery, paymentOfferUpdater);
    }

    @Test
    void missingReplacementStopsBeforePaymentOrSnapshotChanges() {
        var missingOffer = new OfferNotFoundException(2L);
        when(offerQuery.getRequiredOffer(2L)).thenThrow(missingOffer);

        assertThatThrownBy(() -> handler.applyIfChanged(order, payment, 2L)).isSameAs(missingOffer);

        verify(offerQuery).getRequiredOffer(2L);
        verifyNoInteractions(paymentOfferUpdater);
        assertThat(order.getOffer()).isSameAs(original);
        assertThat(order.getBookedOffer()).isSameAs(snapshot);
    }

    @Test
    void paymentRejectionLeavesTheLinkAndBookedTermsIntact() {
        Offer replacement = offerBuilder().idOffer(2L).build();
        when(offerQuery.getRequiredOffer(2L)).thenReturn(replacement);
        var rejection = new OrderOfferChangeNotAllowedException("Payment already settled");
        doThrow(rejection).when(paymentOfferUpdater).updateAfterOfferChange(payment, replacement);

        assertThatThrownBy(() -> handler.applyIfChanged(order, payment, 2L)).isSameAs(rejection);

        assertThat(order.getOffer()).isSameAs(original);
        assertThat(order.getBookedOffer()).isSameAs(snapshot);
    }

    private void assertOfferReplaced(Offer replacement) {
        when(offerQuery.getRequiredOffer(replacement.getIdOffer())).thenReturn(replacement);

        assertThat(handler.applyIfChanged(order, payment, replacement.getIdOffer())).isTrue();

        verify(offerQuery).getRequiredOffer(replacement.getIdOffer());
        verify(paymentOfferUpdater).updateAfterOfferChange(payment, replacement);
        assertThat(order.getOffer()).isSameAs(replacement);
        assertThat(order.getBookedOffer()).isEqualTo(BookedOffer.from(replacement)).isNotSameAs(snapshot);
    }
}
