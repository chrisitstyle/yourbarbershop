package pl.barbershopproject.barbershop.idempotency;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.barbershopproject.barbershop.appointment.AppointmentSlot;
import pl.barbershopproject.barbershop.appointment.AppointmentSlotRepository;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.integration.AbstractRepositoryTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetToken;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.UserTestEntities;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

class LocalDateTimePersistenceIntegrationTest extends AbstractRepositoryTest {

    // Valid in Warsaw, but inside the spring gap when the JVM runs in New York.
    private static final LocalDateTime VISIT = LocalDateTime.parse("2026-03-08T02:30:00");
    private static final LocalDateTime CREATED = VISIT.minusMinutes(15);
    private static final LocalDateTime EVENT = CREATED.withNano(123456000);
    private static final Instant HOLD_UNTIL = Instant.parse("2026-03-08T01:30:00.654321Z");

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private AppointmentSlotRepository slots;
    @Autowired
    private PaymentRepository payments;
    @Autowired
    private IdempotencyRequestRepository requests;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void localOrderAndPaymentFieldsKeepTheirWallTimeAndColumnPrecision() {
        var user = persistUser();
        var offer = OfferTestEntities.createUnsavedOffer();
        entityManager.persist(offer);
        var order = OrderTestEntities.createOrder(user, offer, CREATED, VISIT, OrderStatus.NOWE);
        var guest = GuestOrderTestEntities.createGuestOrder("Jan", "Nowak", "123456789",
                "guest@example.com", offer, CREATED, VISIT, OrderStatus.NOWE);
        guest.setBookedOffer(BookedOffer.from(offer));
        entityManager.persist(order);
        entityManager.persist(guest);
        var payment = payments.save(Payment.builder().order(order).amount(offer.getCost()).currency("PLN")
                .paymentMethod(PaymentMethod.BLIK_ONLINE).paymentStatus(PaymentStatus.OPLACONA)
                .stripeCheckoutIdempotencyKey("time-test")
                .createdAt(EVENT).paidAt(EVENT.plusSeconds(1)).checkoutHoldUntil(HOLD_UNTIL).build());
        var request = IdempotencyRequest.start(IdempotencyOperation.ORDER_CREATION, "time-test",
                "a".repeat(64), user.getIdUser(), EVENT);
        request.markResourceCreated(order.getIdOrder(), PaymentCheckoutRequest.from(payment, offer.getKind()), EVENT);
        request.markCompleted(null, EVENT.plusSeconds(2));
        requests.saveAndFlush(request);
        entityManager.clear();

        var savedOrder = entityManager.find(Order.class, order.getIdOrder());
        var savedGuest = entityManager.find(GuestOrder.class, guest.getIdGuestOrder());
        var savedPayment = payments.findById(payment.getIdPayment()).orElseThrow();
        var savedRequest = requests.findByOperationAndIdempotencyKey(
                IdempotencyOperation.ORDER_CREATION, "time-test").orElseThrow();
        assertAll(
                () -> assertThat(savedOrder.getOrderDate()).isEqualTo(CREATED),
                () -> assertThat(savedOrder.getVisitDate()).isEqualTo(VISIT),
                () -> assertThat(savedGuest.getOrderDate()).isEqualTo(CREATED),
                () -> assertThat(savedGuest.getVisitDate()).isEqualTo(VISIT),
                () -> assertThat(savedPayment.getCreatedAt()).isEqualTo(EVENT),
                () -> assertThat(savedPayment.getPaidAt()).isEqualTo(EVENT.plusSeconds(1)),
                () -> assertThat(savedRequest.getCreatedAt()).isEqualTo(EVENT),
                () -> assertThat(savedRequest.getUpdatedAt()).isEqualTo(EVENT.plusSeconds(2)),
                () -> assertThat(savedRequest.getCompletedAt()).isEqualTo(EVENT.plusSeconds(2)),
                () -> assertThat(savedPayment.getCheckoutHoldUntil()).isEqualTo(HOLD_UNTIL),
                () -> assertThat(payments.findPaymentLinkSnapshot(payment.getIdPayment()).orElseThrow()
                        .visitDate()).isEqualTo(VISIT));
    }

    private void insertSlotOwner() {
        jdbc.update("""
                INSERT INTO user_order(id_order,order_date,visit_date,booked_offer_name,booked_offer_price,order_status)
                VALUES (123,?,?,'Cut',20,'NOWE')
                """, CREATED, VISIT);
    }

    @Test
    void storedSlotsAreReadSortedAndReleasedByTheirExactLocalTime() {
        var later = VISIT.plusMinutes(45);
        insertSlotOwner();
        jdbc.update("insert into appointment_slot (visit_date,id_order) values (?,123), (?,123)", later, VISIT);
        assertThat(slots.findAll(Sort.by("visitDate"))).extracting(AppointmentSlot::getVisitDate)
                .containsExactly(VISIT, later);
        jdbc.update("DELETE FROM appointment_slot WHERE visit_date=? AND id_order=123", VISIT);
        entityManager.flush();
        entityManager.clear();
        assertThat(slots.findAll()).extracting(AppointmentSlot::getVisitDate).containsExactly(later);
    }

    @Test
    void slotWrittenByHibernateMatchesTheLocalSqlValue() {
        insertSlotOwner();
        var slot = slots.saveAndFlush(AppointmentSlot.builder().idOrder(123L).visitDate(VISIT).build());
        assertThat(jdbc.queryForObject("select visit_date from appointment_slot where id_appointment_slot = ?",
                LocalDateTime.class, slot.getIdAppointmentSlot())).isEqualTo(VISIT);
    }

    @Test
    void resetExpiryRetainsItsEpochSecondInTimestampColumn() {
        var expiry = Instant.parse("2026-10-25T01:30:00Z");
        var token = new PasswordResetToken(null, "time-test", persistUser(), expiry);
        entityManager.persist(token);
        entityManager.flush();
        entityManager.clear();
        assertThat(entityManager.find(PasswordResetToken.class, token.getId()).getExpiryDate()).isEqualTo(expiry);
        assertThat(jdbc.queryForObject("select unix_timestamp(expiry_date) from password_reset_token where id = ?",
                Long.class, token.getId())).isEqualTo(expiry.getEpochSecond());
    }

    private User persistUser() {
        var user = UserTestEntities.createUser("Jan", "Nowak", "time@example.com", Role.USER);
        entityManager.persist(user);
        return user;
    }
}
