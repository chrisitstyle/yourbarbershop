package pl.barbershopproject.barbershop.appointment.live;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Change;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Range;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies transaction-scoped aggregation before a change reaches individual SSE connections. */
@RecordApplicationEvents
class AppointmentCalendarChangedEventIntegrationTest extends BaseIntegrationTest {

    private static final LocalDateTime START = LocalDateTime.of(2027, 1, 19, 10, 0);

    @Autowired private ApplicationEventPublisher publisher;
    @Autowired private ApplicationEvents events;
    @Autowired private TransactionTemplate transactions;

    private final Order order = Order.builder()
            .idOrder(15L)
            .visitDate(START)
            .orderStatus(OrderStatus.NOWE)
            .bookedOffer(BookedOffer.from(Offer.builder()
                    .kind("Cut").cost(BigDecimal.TEN)
                    .durationMinutes(35).bufferMinutes(10)
                    .build()))
            .build();

    private final Payment payment = Payment.builder().order(order).build();

    @Test
    void changesOutsideATransactionDoNotPublishEvents() {
        AppointmentCalendarChangedEvent.track(publisher, order, Kind.UPDATED);
        AppointmentCalendarChangedEvent.payment(publisher, payment);

        assertThat(events.stream(AppointmentCalendarChangedEvent.class)).isEmpty();
    }

    @Test
    void unchangedEditProducesNoCalendarFrame() {
        transactions.executeWithoutResult(tx ->
                AppointmentCalendarChangedEvent.track(publisher, order, Kind.UPDATED));

        assertThat(singleChange()).isNull();
    }

    @Test
    void paymentChangeSurvivesAnEditWithoutAVersionChange() {
        transactions.executeWithoutResult(tx -> {
            AppointmentCalendarChangedEvent.track(publisher, order, Kind.UPDATED);
            AppointmentCalendarChangedEvent.payment(publisher, payment);
        });

        assertThat(singleChange()).isEqualTo(new Change(
                "order:15", order.getVersion(), Kind.PAYMENT_CHANGED, null, new Range(START, START.plusMinutes(45))));
    }

    @Test
    void expiryCombinesPaymentAndCancellationAndRemovesTheBufferFromTheCurrentRange() {
        transactions.executeWithoutResult(tx -> {
            AppointmentCalendarChangedEvent.payment(publisher, payment);
            AppointmentCalendarChangedEvent.track(publisher, order, Kind.CANCELLED);
            order.setOrderStatus(OrderStatus.ANULOWANE);
        });

        assertThat(singleChange()).isEqualTo(new Change("order:15", order.getVersion(), Kind.CANCELLED,
                new Range(START, START.plusMinutes(45)), new Range(START, START.plusMinutes(35))));
    }

    private Change singleChange() {
        var changes = events.stream(AppointmentCalendarChangedEvent.class).toList();
        assertThat(changes).hasSize(1);

        return changes.getFirst().committed();
    }
}
