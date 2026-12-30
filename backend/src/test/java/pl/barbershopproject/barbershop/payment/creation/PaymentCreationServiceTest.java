package pl.barbershopproject.barbershop.payment.creation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.*;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationProperties;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities.guestOrderBuilder;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.createBookedOffer;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.createOffer;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.orderBuilder;

@ExtendWith(MockitoExtension.class)
class PaymentCreationServiceTest {

    private static final Long PAYMENT_ID = 15L;

    private static final LocalDateTime PAYMENT_CREATED_AT = LocalDateTime
            .of(2026, Month.AUGUST, 2, 20, 0);

    private final Clock clock = Clock.fixed(Instant.parse("2026-08-02T18:00:00Z"), ZoneOffset.UTC);

    @Mock
    private PaymentRepository paymentRepository;

    private PaymentCreationService paymentCreationService;
    private PaymentDeadlinePolicy paymentDeadlinePolicy;

    @BeforeEach
    void setUp() {
        paymentCreationService = new PaymentCreationService(paymentRepository, stripeProperties(" pln "));
        paymentDeadlinePolicy = new PaymentDeadlinePolicy(clock,
                new CheckoutReconciliationProperties(
                        Duration.ofMinutes(15), Duration.ofMinutes(1), 50, 6,
                        Duration.ofMinutes(2), Duration.ofHours(1)));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldCreateOnlinePaymentForOrder(PaymentMethod method) {
        Offer offer = createOffer();

        Order order = orderBuilder().offer(offer).bookedOffer(createBookedOffer(offer)).build();

        givenRepositoryReturnsPaymentWithId();

        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(method, order.getVisitDate());
        PaymentCreationResult result = paymentCreationService.createForOrder(order, paymentContext);

        Payment payment = result.payment();
        PaymentCheckoutRequest checkoutRequest = result.checkoutRequest();

        assertThat(payment.getIdPayment()).isEqualTo(PAYMENT_ID);
        assertThat(payment.getOrder()).isSameAs(order);
        assertThat(payment.getGuestOrder()).isNull();
        assertThat(payment.getPaymentMethod()).isEqualTo(method);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        assertThat(payment.getCheckoutHoldUntil()).isEqualTo(clock.instant().plus(Duration.ofMinutes(15)));
        assertThat(payment.getCheckoutNextCheckAt()).isEqualTo(payment.getCheckoutHoldUntil());
        assertThat(payment.getCheckoutAttemptStartedAt()).isNull();
        assertThat(payment.getAmount()).isEqualByComparingTo(order.getBookedOffer().getPrice());
        assertThat(payment.getCurrency()).isEqualTo("PLN");
        assertThat(payment.getCreatedAt()).isEqualTo(PAYMENT_CREATED_AT);
        assertThat(payment.getStripeCheckoutSessionId()).isNull();

        assertThat(payment.isForOrder()).isTrue();
        assertThat(payment.isForGuestOrder()).isFalse();
        assertThat(order.getPayment()).isSameAs(payment);

        assertThat(checkoutRequest.paymentId()).isEqualTo(PAYMENT_ID);
        assertThat(checkoutRequest.paymentMethod()).isEqualTo(method);
        assertThat(checkoutRequest.paymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        assertThat(checkoutRequest.amount()).isEqualByComparingTo(order.getBookedOffer().getPrice());
        assertThat(checkoutRequest.currency()).isEqualTo("PLN");
        assertThat(checkoutRequest.productName()).isEqualTo(order.getBookedOffer().getName());
        assertThat(checkoutRequest.requiresOnlineCheckout()).isTrue();

        verify(paymentRepository).saveAndFlush(same(payment));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldCreateOnlinePaymentForGuestOrder(PaymentMethod method) {
        Offer offer = createOffer();

        GuestOrder guestOrder = guestOrderBuilder().offer(offer).bookedOffer(createBookedOffer(offer)).build();

        givenRepositoryReturnsPaymentWithId();

        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(method, guestOrder.getVisitDate());
        PaymentCreationResult result = paymentCreationService.createForGuestOrder(guestOrder, paymentContext);

        Payment payment = result.payment();
        PaymentCheckoutRequest checkoutRequest = result.checkoutRequest();

        assertThat(payment.getIdPayment()).isEqualTo(PAYMENT_ID);
        assertThat(payment.getOrder()).isNull();
        assertThat(payment.getGuestOrder()).isSameAs(guestOrder);
        assertThat(payment.getPaymentMethod()).isEqualTo(method);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        assertThat(payment.getCheckoutHoldUntil()).isEqualTo(clock.instant().plus(Duration.ofMinutes(15)));
        assertThat(payment.getCheckoutNextCheckAt()).isEqualTo(payment.getCheckoutHoldUntil());
        assertThat(payment.getCheckoutAttemptStartedAt()).isNull();
        assertThat(payment.getAmount()).isEqualByComparingTo(guestOrder.getBookedOffer().getPrice());
        assertThat(payment.getCurrency()).isEqualTo("PLN");
        assertThat(payment.getCreatedAt()).isEqualTo(PAYMENT_CREATED_AT);
        assertThat(payment.getStripeCheckoutSessionId()).isNull();

        assertThat(payment.isForOrder()).isFalse();
        assertThat(payment.isForGuestOrder()).isTrue();
        assertThat(guestOrder.getPayment()).isSameAs(payment);

        assertThat(checkoutRequest.paymentId()).isEqualTo(PAYMENT_ID);
        assertThat(checkoutRequest.productName()).isEqualTo(guestOrder.getBookedOffer().getName());
        assertThat(checkoutRequest.requiresOnlineCheckout()).isTrue();

        verify(paymentRepository).saveAndFlush(same(payment));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"GOTOWKA", "KARTA_NA_MIEJSCU"})
    void shouldCreateOfflinePaymentWithCheckoutRequest(PaymentMethod paymentMethod) {
        Offer offer = createOffer();

        Order order = orderBuilder().offer(offer).bookedOffer(createBookedOffer(offer)).build();

        givenRepositoryReturnsPaymentWithId();

        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(paymentMethod, order.getVisitDate());
        PaymentCreationResult result = paymentCreationService.createForOrder(order, paymentContext);

        Payment payment = result.payment();
        PaymentCheckoutRequest checkoutRequest = result.checkoutRequest();

        assertThat(payment.getPaymentMethod()).isEqualTo(paymentMethod);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.NIE_WYMAGANA);
        assertThat(payment.getCheckoutHoldUntil()).isNull();
        assertThat(payment.getCheckoutNextCheckAt()).isNull();
        assertThat(payment.getStripeCheckoutSessionId()).isNull();

        assertThat(checkoutRequest.paymentMethod()).isEqualTo(paymentMethod);
        assertThat(checkoutRequest.paymentStatus()).isEqualTo(PaymentStatus.NIE_WYMAGANA);
        assertThat(checkoutRequest.requiresOnlineCheckout()).isFalse();

        verify(paymentRepository).saveAndFlush(same(payment));
    }

    @Test
    void shouldThrowExceptionWhenOrderIsNull() {
        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(PaymentMethod.GOTOWKA, PAYMENT_CREATED_AT);
        assertThatThrownBy(() -> paymentCreationService.createForOrder(null, paymentContext))
                .isInstanceOf(NullPointerException.class).hasMessage("Order nie może być null");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void shouldThrowExceptionWhenGuestOrderIsNull() {
        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(PaymentMethod.GOTOWKA, PAYMENT_CREATED_AT);
        assertThatThrownBy(() -> paymentCreationService.createForGuestOrder(null, paymentContext))
                .isInstanceOf(NullPointerException.class).hasMessage("GuestOrder nie może być null");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void shouldThrowExceptionWhenOrderHasNoBookedOffer() {
        Order order = orderBuilder().bookedOffer(null).build();

        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(PaymentMethod.GOTOWKA, order.getVisitDate());
        assertThatThrownBy(() -> paymentCreationService.createForOrder(order, paymentContext))
                .isInstanceOf(NullPointerException.class).hasMessage("BookedOffer nie może być null");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void shouldThrowExceptionWhenPaymentMethodIsNull() {
        assertThatThrownBy(() -> paymentDeadlinePolicy.preparePayment(null, PAYMENT_CREATED_AT.plusHours(1)))
                .isInstanceOf(NullPointerException.class).hasMessage("PaymentMethod nie może być null");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void shouldRejectNullCurrency() {
        assertThatThrownBy(() -> stripeProperties(null))
                .isInstanceOf(NullPointerException.class).hasMessage("Waluta nie może być null");
    }

    @Test
    void shouldRejectBlankCurrency() {
        assertThatThrownBy(() -> stripeProperties("   "))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Waluta nie może być pusta");
    }

    private StripeProperties stripeProperties(String currency) {
        return new StripeProperties(URI.create("http://localhost"), "sk_test_creation", "whsec_test_creation", currency,
                "http://localhost/success", "http://localhost/cancel");
    }

    private void givenRepositoryReturnsPaymentWithId() {
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            payment.setIdPayment(PAYMENT_ID);
            return payment;
        });
    }
}
