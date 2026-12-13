package pl.barbershopproject.barbershop.payment.link;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.payment.PaymentCheckout;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutService;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutSessionDetails;
import pl.barbershopproject.barbershop.payment.stripe.checkout.StripeCheckoutSessionStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentLinkServiceTest {

    private static final String TOKEN = "payment-link-token";
    private static final Long PAYMENT_ID = 15L;
    private static final String SESSION_ID = "cs_test_123";
    private static final String CHECKOUT_URL = "https://checkout.stripe.com/c/pay/cs_test_123";
    private static final String STRIPE_CHECKOUT_IDEMPOTENCY_KEY = "550e8400-e29b-41d4-a716-446655440000";
    private static final Instant NOW = Instant.parse("2030-01-10T12:00:00Z");

    @Mock
    private PaymentLinkTokenService paymentLinkTokenService;

    @Mock
    private PaymentLinkPaymentQueryService paymentQueryService;

    @Mock
    private PaymentCheckout paymentCheckout;

    @Mock
    private StripeCheckoutService stripeCheckoutService;

    private PaymentLinkService paymentLinkService;

    @BeforeEach
    void setUp() {
        paymentLinkService = new PaymentLinkService(
                paymentLinkTokenService,
                paymentQueryService,
                paymentCheckout,
                stripeCheckoutService,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void statusReturnsPersistedDeadlineAndServerTimeWithoutCallingStripe() {
        mockPaymentLinkToken();
        var payment = pendingPayment(SESSION_ID);
        when(paymentQueryService.getPayment(PAYMENT_ID)).thenReturn(payment);

        var status = paymentLinkService.getStatus(TOKEN);

        assertThat(status.holdUntil()).isEqualTo(payment.holdUntil());
        assertThat(status.serverTime()).isEqualTo(NOW);
        assertThat(status.paymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        assertThat(status.orderStatus()).isEqualTo(payment.orderStatus());
        verifyNoInteractions(paymentCheckout, stripeCheckoutService);
    }

    @Test
    void reviewKeepsTheOriginalDeadlineButBlocksCheckout() {
        mockPaymentLinkToken();
        var payment = pendingPayment(SESSION_ID);
        var review = new PaymentLinkPaymentData(payment.checkoutRequest(), SESSION_ID, payment.orderStatus(),
                payment.visitDate(), payment.holdUntil(), NOW.plusSeconds(3600));
        when(paymentQueryService.getPayment(PAYMENT_ID)).thenReturn(review);

        var status = paymentLinkService.getStatus(TOKEN);
        assertThat(status.holdUntil()).isEqualTo(review.holdUntil());
        assertThat(status.underReview()).isTrue();
        assertThatThrownBy(() -> paymentLinkService.resolveForPayment(PAYMENT_ID))
                .isInstanceOf(PaymentLinkUnavailableException.class);
        verifyNoInteractions(paymentCheckout, stripeCheckoutService);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"KARTA_ONLINE", "BLIK_ONLINE"})
    void shouldReturnExistingCheckoutUrl_WhenStripeSessionIsOpen(PaymentMethod method) {
        // given
        mockPaymentLinkToken();
        PaymentLinkPaymentData payment =
                new PaymentLinkPaymentData(checkoutRequest(PaymentStatus.OCZEKUJE_NA_PLATNOSC, method),
                        SESSION_ID, OrderStatus.NOWE, futureVisitDate(), NOW.plusSeconds(900), null);

        when(paymentQueryService.getPayment(PAYMENT_ID))
                .thenReturn(payment);

        when(stripeCheckoutService.retrieveCheckoutSession(
                SESSION_ID
        )).thenReturn(
                new StripeCheckoutSessionDetails(
                        SESSION_ID,
                        StripeCheckoutSessionStatus.OPEN,
                        "unpaid",
                        CHECKOUT_URL,
                        NOW.plusSeconds(3600)
                )
        );

        // when
        String result = paymentLinkService.resolveCheckoutUrl(TOKEN);

        // then
        assertThat(result).isEqualTo(CHECKOUT_URL);

        verifyNoInteractions(paymentCheckout);
    }

    @Test
    void shouldCreateCheckout_WhenPaymentHasNoStripeSession() {
        // given
        mockPaymentLinkToken();
        PaymentLinkPaymentData payment = pendingPayment(null);

        when(paymentQueryService.getPayment(PAYMENT_ID))
                .thenReturn(payment);

        when(paymentCheckout.createCheckoutIfRequired(
                payment.checkoutRequest()
        )).thenReturn(CHECKOUT_URL);

        // when
        String result =
                paymentLinkService.resolveCheckoutUrl(TOKEN);

        // then
        assertThat(result).isEqualTo(CHECKOUT_URL);

        verifyNoInteractions(stripeCheckoutService);
    }

    @Test
    void shouldRejectPaymentLink_WhenPaymentIsAlreadyPaid() {
        // given
        mockPaymentLinkToken();

        PaymentLinkPaymentData payment =
                paymentWithStatus(
                        PaymentStatus.OPLACONA,
                        SESSION_ID
                );

        when(paymentQueryService.getPayment(PAYMENT_ID))
                .thenReturn(payment);

        // when then
        assertThatThrownBy(() -> paymentLinkService.resolveCheckoutUrl(TOKEN))
                .isInstanceOf(
                        PaymentLinkUnavailableException.class)
                .hasMessage(
                        "Płatność została już opłacona");

        verifyNoInteractions(
                paymentCheckout,
                stripeCheckoutService);
    }

    @Test
    void shouldRejectPaymentLink_WhenOrderIsCancelled() {
        // given
        mockPaymentLinkToken();

        PaymentLinkPaymentData payment =
                new PaymentLinkPaymentData(
                        checkoutRequest(
                                PaymentStatus.OCZEKUJE_NA_PLATNOSC
                        ),
                        SESSION_ID,
                        OrderStatus.ANULOWANE,
                        futureVisitDate(), NOW.plusSeconds(900), null
                );

        when(paymentQueryService.getPayment(PAYMENT_ID))
                .thenReturn(payment);

        // when then
        assertThatThrownBy(() -> paymentLinkService.resolveCheckoutUrl(TOKEN)
        )
                .isInstanceOf(
                        PaymentLinkUnavailableException.class
                )
                .hasMessage(
                        "Nie można opłacić anulowanej wizyty"
                );

        verifyNoInteractions(
                paymentCheckout,
                stripeCheckoutService);
    }

    @Test
    void shouldRejectPaymentLink_WhenStripeSessionIsExpired() {
        // given
        mockPaymentLinkToken();

        when(paymentQueryService.getPayment(PAYMENT_ID))
                .thenReturn(pendingPayment(SESSION_ID));

        when(stripeCheckoutService.retrieveCheckoutSession(
                SESSION_ID
        )).thenReturn(
                new StripeCheckoutSessionDetails(
                        SESSION_ID,
                        StripeCheckoutSessionStatus.EXPIRED,
                        "unpaid",
                        null,
                        NOW.minusSeconds(1)
                )
        );

        // when then
        assertThatThrownBy(() -> paymentLinkService.resolveCheckoutUrl(TOKEN)
        )
                .isInstanceOf(
                        PaymentLinkUnavailableException.class
                )
                .hasMessage(
                        "Sesja płatności wygasła");

        verifyNoInteractions(paymentCheckout);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-03-29T00:59:59Z, 2026-03-29T01:59:59",
            "2026-03-29T01:00:00Z, 2026-03-29T03:00:00",
            "2026-10-25T00:59:59Z, 2026-10-25T02:59:59",
            "2026-10-25T01:00:00Z, 2026-10-25T02:00:00"
    })
    void shouldClosePaymentLinkAtLocalVisitTime(Instant instant, LocalDateTime localTime) {
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        PaymentLinkService service = new PaymentLinkService(paymentLinkTokenService, paymentQueryService,
                paymentCheckout, stripeCheckoutService, clock);
        mockPaymentLinkToken();
        PaymentCheckoutRequest checkout = checkoutRequest(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        when(paymentQueryService.getPayment(PAYMENT_ID)).thenReturn(
                new PaymentLinkPaymentData(checkout, null, OrderStatus.NOWE, localTime, instant.plusSeconds(900), null),
                new PaymentLinkPaymentData(checkout, null, OrderStatus.NOWE, localTime.plusSeconds(1), instant.plusSeconds(900), null));
        when(paymentCheckout.createCheckoutIfRequired(checkout)).thenReturn(CHECKOUT_URL);

        assertThatThrownBy(() -> service.resolveCheckoutUrl(TOKEN))
                .isInstanceOf(PaymentLinkUnavailableException.class)
                .hasMessage("Nie można opłacić wizyty, której termin już minął");
        assertThat(service.resolveCheckoutUrl(TOKEN)).isEqualTo(CHECKOUT_URL);
    }

    @Test
    void shouldNotRecreateMissingSessionAfterStripeMayHavePrunedItsKey() {
        PaymentLinkPaymentData payment = new PaymentLinkPaymentData(
                checkoutRequest(PaymentStatus.OCZEKUJE_NA_PLATNOSC, PaymentMethod.BLIK_ONLINE),
                null, OrderStatus.NOWE, futureVisitDate(), NOW.minus(Duration.ofHours(24)), null);
        when(paymentQueryService.getPayment(PAYMENT_ID)).thenReturn(payment);

        assertThatThrownBy(() -> paymentLinkService.resolveForPayment(PAYMENT_ID))
                .isInstanceOf(PaymentLinkUnavailableException.class);
        verifyNoInteractions(paymentCheckout, stripeCheckoutService);
    }

    @Test
    void rejectUrlIfHoldExpiresWhileWaitingForStripe() {
        var before = pendingPayment(null);
        var expired = new PaymentLinkPaymentData(before.checkoutRequest(), SESSION_ID, before.orderStatus(),
                before.visitDate(), NOW, null);
        when(paymentQueryService.getPayment(PAYMENT_ID)).thenReturn(before, expired);
        when(paymentCheckout.createCheckoutIfRequired(before.checkoutRequest())).thenReturn(CHECKOUT_URL);
        assertThatThrownBy(() -> paymentLinkService.resolveForPayment(PAYMENT_ID))
                .isInstanceOf(PaymentLinkUnavailableException.class);
    }

    private void mockPaymentLinkToken() {
        when(paymentLinkTokenService.verifyToken(TOKEN))
                .thenReturn(
                        new PaymentLinkToken(
                                PAYMENT_ID,
                                NOW.plusSeconds(3600)));
    }

    private PaymentLinkPaymentData pendingPayment(
            String sessionId
    ) {
        return paymentWithStatus(
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                sessionId);
    }

    private PaymentLinkPaymentData paymentWithStatus(
            PaymentStatus paymentStatus,
            String sessionId
    ) {
        return new PaymentLinkPaymentData(
                checkoutRequest(paymentStatus),
                sessionId,
                OrderStatus.NOWE,
                futureVisitDate(), NOW.plusSeconds(900), null
        );
    }

    private PaymentCheckoutRequest checkoutRequest(
            PaymentStatus paymentStatus
    ) {
        return checkoutRequest(paymentStatus, PaymentMethod.KARTA_ONLINE);
    }

    private PaymentCheckoutRequest checkoutRequest(PaymentStatus paymentStatus, PaymentMethod method) {
        return new PaymentCheckoutRequest(
                PAYMENT_ID,
                method,
                paymentStatus,
                STRIPE_CHECKOUT_IDEMPOTENCY_KEY,
                BigDecimal.valueOf(80),
                "PLN",
                "Strzyżenie"
        );
    }

    private LocalDateTime futureVisitDate() {
        return LocalDateTime.of(
                2030,
                Month.JANUARY,
                11,
                12,
                0);
    }
}
