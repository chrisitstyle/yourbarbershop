package pl.barbershopproject.barbershop.integration.appointment;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Exercises the reservation contract through Spring's proxy and the shared JPA/JDBC transaction. */
class AppointmentReservationServiceIntegrationTest extends BaseIntegrationTest {
    private static final LocalDateTime START = LocalDateTime.parse("2027-01-19T10:00");
    @Autowired AppointmentReservation service;
    @Autowired AppointmentBookingPolicy appointmentBookingPolicy;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;

    private Order order(long id, LocalDateTime start, int duration, int buffer) {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,
                    booked_offer_duration_minutes, booked_offer_buffer_minutes, order_status)
                VALUES (?, '2026-01-01', ?, 'Haircut', 20, ?, ?, 'NOWE')
                """, id, start, duration, buffer);
        return Order.builder().idOrder(id).visitDate(start).orderStatus(OrderStatus.NOWE)
                .bookedOffer(bookedOfferFor(duration, buffer)).build();
    }

    private BookedOffer bookedOfferFor(int duration, int buffer) {
        return BookedOffer.from(Offer.builder().kind("Haircut").cost(BigDecimal.TEN)
                .durationMinutes(duration).bufferMinutes(buffer).build());
    }

    private List<Long> ids(long id) {
        return jdbc.queryForList("SELECT id_appointment_slot FROM appointment_slot WHERE id_order=? ORDER BY visit_date",
                Long.class, id);
    }

    @Test
    void everyReservationOperationRequiresTheCallingTransactionEvenForUnchangedOrders() {
        var existing = order(1, START, 30, 0);
        AppointmentBookingPolicy.BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        assertThatThrownBy(() -> service.reserveSlot(existing, bookingWindow))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.reserveAdminSlot(existing, bookingWindow))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.updateAdminSlots(existing, START, OrderStatus.NOWE, false))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(ids(1)).isEmpty();

        transactions.executeWithoutResult(tx -> service.reserveSlot(existing, bookingWindow));
        List<Long> before = ids(1);
        assertThatThrownBy(() -> service.releaseIfReserved(existing))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(ids(1)).hasSize(6).isEqualTo(before);
    }

    @Test
    void identicalContainedBufferOnlyAndPartialCollisionsRollBackWhileAdjacentRangesFit() {
        var first = order(1, START, 30, 15);
        transactions.executeWithoutResult(tx -> service.reserveSlot(first, appointmentBookingPolicy.currentWindow()));
        assertThat(ids(1)).hasSize(9);
        for (int offset : new int[]{0, 15, 30, -15, -30}) {
            var conflicting = order(100 + offset, START.plusMinutes(offset), offset == -30 ? 90 : 30, 0);
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                    service.reserveSlot(conflicting, appointmentBookingPolicy.currentWindow())))
                    .isInstanceOf(AppointmentSlotTakenException.class);
            assertThat(ids(conflicting.getIdOrder())).isEmpty();
        }
        var next = order(2, START.plusMinutes(45), 30, 0);
        transactions.executeWithoutResult(tx -> service.reserveSlot(next, appointmentBookingPolicy.currentWindow()));
        assertThat(ids(2)).hasSize(6);
        transactions.executeWithoutResult(tx -> service.releaseIfReserved(first));
        assertThat(ids(1)).isEmpty();
        assertThat(ids(2)).hasSize(6);
    }

    private void reservePaidOrder() {
        var original = order(1, START, 30, 0);
        jdbc.update("""
                INSERT INTO payment(id_order,payment_method,payment_status,amount,currency,created_at,paid_at)
                VALUES (1,'KARTA_ONLINE','OPLACONA',20,'PLN','2026-01-01','2026-01-01')
                """);
        transactions.executeWithoutResult(tx -> service.reserveSlot(original, appointmentBookingPolicy.currentWindow()));
    }

    @Test
    void refundLookupDoesNotFlushPendingOfferChangesAndSlotWritesRollBackWithJpa(@Autowired EntityManager entities) {
        reservePaidOrder();
        List<Long> originalIds = ids(1);
        LocalDateTime targetStart = START.plusMinutes(15);

        transactions.executeWithoutResult(tx -> {
            Order managed = entities.find(Order.class, 1L);
            managed.setBookedOffer(bookedOfferFor(35, 10));
            service.updateAdminSlots(managed, targetStart, OrderStatus.NOWE, true);
            // Before the caller flushes, only the JDBC unit changes should be visible on this connection.
            assertThat(ids(1)).hasSize(9);
            assertThat(jdbc.queryForObject("SELECT version FROM user_order WHERE id_order=1", Long.class)).isZero();
            managed.setVisitDate(targetStart);
            entities.flush();
            assertThat(managed.getVersion()).isEqualTo(1);
            tx.setRollbackOnly();
        });

        assertThat(ids(1)).hasSize(6).isEqualTo(originalIds);
        assertThat(jdbc.queryForObject("SELECT version FROM user_order WHERE id_order=1", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT visit_date FROM user_order WHERE id_order=1", LocalDateTime.class))
                .isEqualTo(START);
    }

    @Test
    void pendingRefundBlocksMoveEvenWhenPaymentIsStillPaid(@Autowired EntityManager entities) {
        reservePaidOrder();
        List<Long> originalIds = ids(1);
        LocalDateTime targetStart = START.plusMinutes(15);
        jdbc.update("""
                INSERT INTO payment_refund(id_payment,idempotency_key,amount,currency,refund_status,requested_at)
                SELECT id_payment,'move-refund',20,'PLN','PENDING','2026-01-02' FROM payment WHERE id_order=1
                """);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.updateAdminSlots(entities.find(Order.class, 1L), targetStart, OrderStatus.NOWE, false)))
                .isInstanceOf(ReschedulingPolicy.Conflict.class).hasMessage("PAYMENT_NOT_ELIGIBLE");
        assertThat(ids(1)).isEqualTo(originalIds);
    }

    @Test
    void offGridAdminMovePreservesTheExistingUnits(@Autowired EntityManager entities) {
        reservePaidOrder();
        List<Long> originalIds = ids(1);
        LocalDateTime offGridStart = START.plusMinutes(16);

        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.updateAdminSlots(entities.find(Order.class, 1L), offGridStart, OrderStatus.NOWE, false)))
                .isInstanceOf(InvalidAppointmentRequestException.class)
                .hasMessageContaining("siatką godzin pracy salonu");

        assertThat(ids(1)).hasSize(6).isEqualTo(originalIds);
    }

    @Test
    void movesKeepSharedIdsAndFailedExtensionPreservesOriginalUnits(@Autowired EntityManager entities) {
        reservePaidOrder();
        var next = order(2, START.plusHours(1), 30, 0);
        transactions.executeWithoutResult(tx -> service.reserveSlot(next, appointmentBookingPolicy.currentWindow()));

        List<Long> before = ids(1);
        LocalDateTime moved = START.plusMinutes(15);
        transactions.executeWithoutResult(tx -> {
            Order first = entities.find(Order.class, 1L);
            service.updateAdminSlots(first, moved, OrderStatus.NOWE, false);
            first.setVisitDate(moved);
        });

        List<Long> movedIds = ids(1);
        assertThat(movedIds).hasSize(6).startsWith(before.subList(3, 6).toArray(Long[]::new));

        assertThatThrownBy(() -> changeService(entities, bookedOfferFor(45, 5)))
                .isInstanceOf(AppointmentSlotTakenException.class);
        assertThat(ids(1)).isEqualTo(movedIds);

        changeService(entities, bookedOfferFor(35, 10));
        assertThat(ids(1)).hasSize(9).containsAll(movedIds);

        changeService(entities, bookedOfferFor(15, 0));
        assertThat(ids(1)).isEqualTo(movedIds.subList(0, 3));
        assertThat(ids(2)).hasSize(6);
    }

    private void changeService(EntityManager entities, BookedOffer bookedOffer) {
        transactions.executeWithoutResult(tx -> {
            Order first = entities.find(Order.class, 1L);
            first.setBookedOffer(bookedOffer);
            service.updateAdminSlots(first, first.getVisitDate(), OrderStatus.NOWE, true);
        });
    }

    @Test
    void cancellationReactivationAndDownstreamFailureAreAtomic() {
        var first = order(1, START, 180, 30);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
            service.reserveSlot(first, appointmentBookingPolicy.currentWindow());
            assertThat(ids(1)).hasSize(42);
            throw new IllegalStateException("payment creation failed");
        })).hasMessage("payment creation failed");
        assertThat(ids(1)).isEmpty();

        first.setOrderStatus(OrderStatus.ANULOWANE);
        transactions.executeWithoutResult(tx -> service.updateAdminSlots(first, START, OrderStatus.NOWE, false));
        assertThat(ids(1)).hasSize(42);

        first.setOrderStatus(OrderStatus.NOWE);
        transactions.executeWithoutResult(tx -> service.updateAdminSlots(first, START, OrderStatus.ANULOWANE, false));
        assertThat(ids(1)).isEmpty();
    }

    @Test
    void serviceChangeRetainsFiveMinuteStartButNewCustomerBookingsStillRequireQuarterHours() {
        var legacy = order(1, START.plusMinutes(5), 30, 0);
        transactions.executeWithoutResult(tx ->
                service.reserveAdminSlot(legacy, appointmentBookingPolicy.currentWindow()));
        List<Long> originalIds = ids(1);

        legacy.setBookedOffer(bookedOfferFor(35, 10));
        transactions.executeWithoutResult(tx ->
                service.updateAdminSlots(legacy, legacy.getVisitDate(), OrderStatus.NOWE, true));

        List<Long> extendedIds = ids(1);
        assertThat(extendedIds).hasSize(9).containsAll(originalIds);

        var customerOrder = order(2, START.plusMinutes(20), 30, 0);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.reserveSlot(customerOrder, appointmentBookingPolicy.currentWindow())))
                .isInstanceOf(InvalidAppointmentRequestException.class);

        assertThat(ids(1)).isEqualTo(extendedIds);
        assertThat(ids(2)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "2026-03-29T00:55:00Z,2026-03-29T03:00,false",
            "2026-03-29T01:05:00Z,2026-03-29T03:30,false",
            "2026-10-25T00:30:00Z,2026-10-25T02:45,false",
            "2026-10-25T01:30:00Z,2026-10-25T02:45,false",
            "2026-03-30T06:55:00Z,2026-03-30T09:00,true",
            "2026-03-30T07:00:00Z,2026-03-30T09:00,false",
            "2026-10-26T07:55:00Z,2026-10-26T09:00,true",
            "2026-10-26T08:00:00Z,2026-10-26T09:00,false"
    })
    void bookingWritesUseWarsawClockAcrossBothDstTransitions(Instant instant, LocalDateTime start, boolean accepted) {
        var fixedBookingPolicy = new AppointmentBookingPolicy(Clock.fixed(instant, ZoneOffset.UTC));
        assertBookingWrite(fixedBookingPolicy.currentWindow(), start, 35, 10, accepted);
    }

    @ParameterizedTest
    @CsvSource({
            "2027-01-19T09:00,35,10,true",
            "2027-01-19T19:15,35,10,true",
            "2027-01-19T19:15,40,10,false",
            "2027-01-19T23:45,30,0,false"
    })
    void bookingWritesRespectOpeningClosingAndDayBoundary(LocalDateTime start, int duration, int buffer, boolean accepted) {
        assertBookingWrite(appointmentBookingPolicy.currentWindow(), start, duration, buffer, accepted);
    }

    private void assertBookingWrite(AppointmentBookingPolicy.BookingWindow bookingWindow, LocalDateTime start,
                                    int duration, int buffer, boolean accepted) {
        Runnable write = () -> transactions.executeWithoutResult(tx -> {
            var booking = order(1, start, duration, buffer);
            jdbc.update("UPDATE user_order SET order_date=? WHERE id_order=1", start.minusDays(1));
            service.reserveSlot(booking, bookingWindow);
        });
        if (accepted) {
            write.run();
            var expected = new ArrayList<LocalDateTime>();
            for (int n=0; n<duration+buffer; n+=5) expected.add(start.plusMinutes(n));
            assertThat(jdbc.queryForList("SELECT visit_date FROM appointment_slot WHERE id_order=1 ORDER BY visit_date",
                    LocalDateTime.class)).containsExactlyElementsOf(expected);
            assertThat(jdbc.queryForObject("SELECT visit_date FROM user_order WHERE id_order=1", LocalDateTime.class))
                    .isEqualTo(start);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot WHERE id_guest_order IS NOT NULL", Integer.class)).isZero();
        } else {
            assertThatThrownBy(write::run).isInstanceOf(InvalidAppointmentRequestException.class);
            assertThat(ids(1)).isEmpty();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_order WHERE id_order=1", Integer.class)).isZero();
        }
    }

}
