package pl.barbershopproject.barbershop.integration.appointment;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppointmentAvailabilityServiceIntegrationTest extends BaseIntegrationTest {
    private static final LocalDateTime START = LocalDateTime.parse("2027-01-19T10:00");
    @Autowired AppointmentAvailabilityService service;
    @Autowired AppointmentBookingPolicy bookingPolicy;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;

    private Order order(long id, LocalDateTime start, int duration, int buffer) {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,
                    booked_offer_duration_minutes, booked_offer_buffer_minutes, order_status)
                VALUES (?, '2026-01-01', ?, 'Haircut', 20, ?, ?, 'NOWE')
                """, id, start, duration, buffer);
        return Order.builder().idOrder(id).visitDate(start).orderStatus(OrderStatus.NOWE)
                .bookedOffer(snapshot(duration, buffer)).build();
    }

    private BookedOffer snapshot(int duration, int buffer) {
        return BookedOffer.from(Offer.builder().kind("Haircut").cost(BigDecimal.TEN)
                .durationMinutes(duration).bufferMinutes(buffer).build());
    }

    private List<Long> ids(long id) {
        return jdbc.queryForList("SELECT id_appointment_slot FROM appointment_slot WHERE id_order=? ORDER BY visit_date",
                Long.class, id);
    }

    @Test
    void identicalContainedBufferOnlyAndPartialCollisionsRollBackWhileAdjacentRangesFit() {
        var first = order(1, START, 30, 15);
        transactions.executeWithoutResult(tx -> service.reserveSlot(first, bookingPolicy.currentWindow()));
        assertThat(ids(1)).hasSize(9);
        for (int offset : new int[]{0, 15, 30, -15, -30}) {
            var conflicting = order(100 + offset, START.plusMinutes(offset), offset == -30 ? 90 : 30, 0);
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> service.reserveSlot(conflicting, bookingPolicy.currentWindow())))
                    .isInstanceOf(AppointmentSlotTakenException.class);
            assertThat(ids(conflicting.getIdOrder())).isEmpty();
        }
        var next = order(2, START.plusMinutes(45), 30, 0);
        transactions.executeWithoutResult(tx -> service.reserveSlot(next, bookingPolicy.currentWindow()));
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
        transactions.executeWithoutResult(tx -> service.reserveSlot(original, bookingPolicy.currentWindow()));
    }

    @Test
    void refundLookupDoesNotFlushPendingOfferChangesAndSlotWritesRollBackWithJpa(@Autowired EntityManager entities) {
        reservePaidOrder();
        List<Long> originalIds = ids(1);
        LocalDateTime target = START.plusMinutes(15);

        transactions.executeWithoutResult(tx -> {
            Order managed = entities.find(Order.class, 1L);
            managed.setBookedOffer(snapshot(35, 10));
            service.updateAdminSlots(managed, target, OrderStatus.NOWE, true);
            // Before the caller flushes, only the JDBC unit changes should be visible on this connection.
            assertThat(ids(1)).hasSize(9);
            assertThat(jdbc.queryForObject("SELECT version FROM user_order WHERE id_order=1", Long.class)).isZero();
            managed.setVisitDate(target);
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
        LocalDateTime target = START.plusMinutes(15);
        jdbc.update("""
                INSERT INTO payment_refund(id_payment,idempotency_key,amount,currency,refund_status,requested_at)
                SELECT id_payment,'move-refund',20,'PLN','PENDING','2026-01-02' FROM payment WHERE id_order=1
                """);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.updateAdminSlots(entities.find(Order.class, 1L), target, OrderStatus.NOWE, false)))
                .isInstanceOf(ReschedulingPolicy.Conflict.class).hasMessage("PAYMENT_NOT_ELIGIBLE");
        assertThat(ids(1)).isEqualTo(originalIds);
    }

    @Test
    void movesKeepSharedIdsAndFailedExtensionPreservesOriginalUnits() {
        var first = order(1, START, 30, 0);
        var next = order(2, START.plusHours(1), 30, 0);
        transactions.executeWithoutResult(tx -> {
            service.reserveSlot(first, bookingPolicy.currentWindow());
            service.reserveSlot(next, bookingPolicy.currentWindow());
        });
        var before = ids(1);
        var moved = START.plusMinutes(15);
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(first, moved, OrderStatus.NOWE, false));
        first.setVisitDate(moved);
        assertThat(ids(1)).hasSize(6).startsWith(before.subList(3,6).toArray(Long[]::new));
        var original = ids(1);
        first.setBookedOffer(snapshot(45, 5));
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.updateSlotReservation(first, moved, OrderStatus.NOWE, true)))
                .isInstanceOf(AppointmentSlotTakenException.class);
        assertThat(ids(1)).isEqualTo(original);
        first.setBookedOffer(snapshot(35, 10));
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(first, moved, OrderStatus.NOWE, true));
        assertThat(ids(1)).hasSize(9).containsAll(original);
        first.setBookedOffer(snapshot(15, 0));
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(first, moved, OrderStatus.NOWE, true));
        assertThat(ids(1)).isEqualTo(original.subList(0, 3));
        assertThat(ids(2)).hasSize(6);
    }

    @Test
    void cancellationReactivationAndDownstreamFailureAreAtomic() {
        var first = order(1, START, 180, 30);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
            service.reserveSlot(first, bookingPolicy.currentWindow());
            assertThat(ids(1)).hasSize(42);
            throw new IllegalStateException("payment creation failed");
        })).hasMessage("payment creation failed");
        assertThat(ids(1)).isEmpty();
        first.setOrderStatus(OrderStatus.ANULOWANE);
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(first, START, OrderStatus.NOWE, false));
        assertThat(ids(1)).hasSize(42);
        first.setOrderStatus(OrderStatus.NOWE);
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(first, START, OrderStatus.ANULOWANE, false));
        assertThat(ids(1)).isEmpty();
    }
    @Test
    void serviceChangeRetainsGrandfatheredFiveMinuteStartButNewStartsNeedQuarterHours() {
        var legacy = order(1, START.plusMinutes(5), 30, 0);
        for (int n=0; n<30; n+=5) {
            jdbc.update("INSERT INTO appointment_slot(visit_date,id_order) VALUES (?,1)", legacy.getVisitDate().plusMinutes(n));
        }
        legacy.setBookedOffer(snapshot(35, 10));
        transactions.executeWithoutResult(tx -> service.updateSlotReservation(legacy, legacy.getVisitDate(), OrderStatus.NOWE, true));
        assertThat(ids(1)).hasSize(9);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                service.updateSlotReservation(legacy, START.plusMinutes(20), OrderStatus.NOWE, false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(ids(1)).hasSize(9);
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
        var policy = new AppointmentBookingPolicy(Clock.fixed(instant, ZoneOffset.UTC));
        assertBookingWrite(policy.currentWindow(), start, 35, 10, accepted);
    }

    @ParameterizedTest
    @CsvSource({
            "2027-01-19T09:00,35,10,true",
            "2027-01-19T19:15,35,10,true",
            "2027-01-19T19:15,40,10,false",
            "2027-01-19T23:45,30,0,false"
    })
    void bookingWritesRespectOpeningClosingAndDayBoundary(LocalDateTime start, int duration, int buffer, boolean accepted) {
        assertBookingWrite(bookingPolicy.currentWindow(), start, duration, buffer, accepted);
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
            assertThatThrownBy(write::run).isInstanceOf(IllegalArgumentException.class);
            assertThat(ids(1)).isEmpty();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_order WHERE id_order=1", Integer.class)).isZero();
        }
    }

}
