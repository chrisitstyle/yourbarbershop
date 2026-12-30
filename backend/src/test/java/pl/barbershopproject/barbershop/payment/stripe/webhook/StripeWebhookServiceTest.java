package pl.barbershopproject.barbershop.payment.stripe.webhook;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import pl.barbershopproject.barbershop.audit.AuditLogRepository;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities.createGuestOrder;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.createOrder;

@ExtendWith(MockitoExtension.class)
class StripeWebhookServiceTest {

    private static final Long PAYMENT_ID = 15L;
    private static final String PAYMENT_INTENT_ID = "pi_test_failed_123";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private AppointmentReservation appointmentReservation;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private AuditLogRepository auditLogRepository;

    private StripeWebhookService stripeWebhookService;

    @BeforeEach
    void setUp() {
        stripeWebhookService = new StripeWebhookService(
                new ObjectMapper(),
                paymentRepository,
                appointmentReservation,
                eventPublisher,
                Clock.fixed(Instant.parse("2026-01-16T12:00:00Z"), ZoneOffset.UTC),
                auditLogRepository
        );
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"BLIK_ONLINE", "KARTA_ONLINE"})
    void shouldKeepPaymentPending_WhenPaymentIntentFails(PaymentMethod method) {
        // given
        Payment payment = pendingPayment();
        payment.setPaymentMethod(method);

        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
                {
                  "type": "payment_intent.payment_failed",
                  "data": {
                    "object": {
                      "id": "pi_test_failed_123", "currency": "pln", "amount": 8000,
                      "payment_method_types": ["%s"],
                      "metadata": {
                        "paymentId": "15"
                      }
                    }
                  }
                }
                """.formatted(method.stripeCheckoutType());

        // when
        stripeWebhookService.handleEvent(payload);

        // then
        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);

        assertThat(payment.getStripePaymentIntentId())
                .isEqualTo(PAYMENT_INTENT_ID);

        verify(paymentRepository).findForUpdateByIdPayment(PAYMENT_ID);
        verify(paymentRepository).save(payment);
        verifyNoInteractions(
                appointmentReservation,
                eventPublisher
        );
    }

    @Test
    void shouldIgnorePaymentIntentFailure_WhenPaymentIsAlreadyPaid() {
        // given
        Payment payment = Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OPLACONA)
                .stripePaymentIntentId("pi_test_paid")
                .build();

        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
                {
                  "type": "payment_intent.payment_failed",
                  "data": {
                    "object": {
                  "payment_method_types": ["card"],
                      "id": "pi_test_failed_123", "currency": "pln", "amount": 8000,
                      "metadata": {
                        "paymentId": "15"
                      }
                    }
                  }
                }
                """;

        // when
        stripeWebhookService.handleEvent(payload);

        // then
        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.OPLACONA);

        assertThat(payment.getStripePaymentIntentId())
                .isEqualTo("pi_test_paid");

        verify(paymentRepository).findForUpdateByIdPayment(PAYMENT_ID);
        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(
                appointmentReservation,
                eventPublisher
        );
    }


    @Test
    void shouldNotRestoreRefundedPayment_WhenPaymentIntentSucceeded() {
        Payment payment = createRefundedPayment();

        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
            {
              "type": "payment_intent.succeeded",
              "data": {
                "object": {
                  "payment_method_types": ["card"],
                  "id": "pi_test_refunded", "status": "succeeded",
                  "metadata": {
                    "paymentId": "15"
                  }
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.ZWROCONA);

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(
                appointmentReservation,
                eventPublisher
        );
    }

    @Test
    void shouldNotRestoreRefundedPayment_WhenCheckoutCompleted() {
        Payment payment = createRefundedPayment();

        when(paymentRepository.findByStripeCheckoutSessionId("cs_test_refunded"))
                .thenReturn(Optional.of(payment));

        String payload = """
            {
              "type": "checkout.session.completed",
              "data": {
                "object": {
                  "payment_method_types": ["card"],
                  "id": "cs_test_refunded",
                  "payment_status": "paid", "payment_intent": "pi_test_refunded"
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.ZWROCONA);

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(
                appointmentReservation,
                eventPublisher
        );
    }

    @Test
    void shouldNotExpirePreviouslyRefundedPayment() {
        Payment payment = createRefundedPayment();

        when(paymentRepository.findByStripeCheckoutSessionId("cs_test_refunded"))
                .thenReturn(Optional.of(payment));

        String payload = """
            {
              "type": "checkout.session.expired",
              "data": {
                "object": {
                  "payment_method_types": ["card"],
                  "id": "cs_test_refunded"
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.ZWROCONA);

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(appointmentReservation, eventPublisher);
    }

    @Test
    void shouldNotModifyPayment_WhenPartialChargeRefundEventArrives() {
        String payload = """
            {
              "type": "charge.refunded",
              "data": {
                "object": {
                  "id": "ch_test_partial",
                  "payment_status": "paid", "payment_intent": "pi_test_refunded",
                  "amount": 8000,
                  "amount_refunded": 2000
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        verifyNoInteractions(
                paymentRepository,
                appointmentReservation,
                eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({
            "checkout.session.completed, PLN, eur",
            "payment_intent.succeeded, eur, PLN",
            "payment_intent.succeeded, USD, usd",
            "checkout.session.completed, PLN,"
    })
    void shouldRejectSettlementInUnsupportedCurrency(String eventType, String storedCurrency, String stripeCurrency) {
        Payment payment = Payment.builder()
                .paymentMethod(PaymentMethod.BLIK_ONLINE)
                .currency(storedCurrency)
                .paymentStatus(PaymentStatus.OCZEKUJE_NA_PLATNOSC)
                .build();
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String payload = settlementPayload(eventType, stripeCurrency);

        assertThatThrownBy(() -> stripeWebhookService.handleEvent(payload))
                .isInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Only PLN payments can be settled");
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({"checkout.session.completed, pLn, BLIK_ONLINE", "payment_intent.succeeded, pln, BLIK_ONLINE",
            "checkout.session.completed, pLn, KARTA_ONLINE", "payment_intent.succeeded, pln, KARTA_ONLINE"})
    void shouldSettleStoredPlnWhenStripeCurrencyIsPln(String eventType, String currency, PaymentMethod method) {
        Payment payment = pendingPayment();
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));

        payment.setPaymentMethod(method);
        stripeWebhookService.handleEvent(settlementPayload(eventType, currency).replace("blik", method.stripeCheckoutType()));

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        verify(paymentRepository).save(payment);
    }

    @Test
    void settlesPaymentWithoutPublishingConfirmationWhenCustomerEmailIsNull() {
        Payment payment = pendingPayment();
        var order = createOrder();
        order.getUser().setEmail(null);
        payment.setGuestOrder(null);
        payment.setOrder(order);
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));

        stripeWebhookService.handleEvent(settlementPayload("payment_intent.succeeded", "pln"));

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(payment.getPaidAt()).isNotNull();
        verify(paymentRepository).save(payment);
        verifyNoInteractions(eventPublisher, appointmentReservation, auditLogRepository);
    }

    @Test
    void shouldWaitForPaidWebhookAndConfirmOnlyOnceRegardlessOfDeliveryOrder() {
        Payment payment = pendingPayment();
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String completed = settlementPayload("checkout.session.completed", "pln");
        stripeWebhookService.handleEvent(completed.replace("\"paid\"", "\"unpaid\""));
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        verifyNoInteractions(eventPublisher);

        stripeWebhookService.handleEvent(settlementPayload("payment_intent.succeeded", "pln"));
        stripeWebhookService.handleEvent(completed);
        stripeWebhookService.handleEvent(completed);
        stripeWebhookService.handleEvent(settlementPayload("checkout.session.expired", "pln").replace("\"paid\"", "\"unpaid\""));
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(payment.getStripePaymentIntentId()).isEqualTo("pi_settled");
        verify(eventPublisher).publishEvent(any(Object.class));
        verifyNoInteractions(appointmentReservation);
    }

    @Test
    void shouldReleaseSlotOnceAndPreserveExpiredPaymentOnLateSuccess() {
        Payment payment = pendingPayment();
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String expired = settlementPayload("checkout.session.expired", "pln").replace("\"paid\"", "\"unpaid\"");
        stripeWebhookService.handleEvent(expired);
        stripeWebhookService.handleEvent(expired);
        stripeWebhookService.handleEvent(settlementPayload("payment_intent.succeeded", "pln"));

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.WYGASLA);
        assertThat(payment.getGuestOrder().getOrderStatus()).isEqualTo(OrderStatus.ANULOWANE);
        verify(appointmentReservation).releaseIfReserved(payment.getGuestOrder());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldRecordChargeWithoutConfirmingCancelledReservation() {
        Payment payment = pendingPayment();
        payment.getGuestOrder().setOrderStatus(OrderStatus.ANULOWANE);
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        stripeWebhookService.handleEvent(settlementPayload("payment_intent.succeeded", "pln"));
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        assertThat(payment.getGuestOrder().getOrderStatus()).isEqualTo(OrderStatus.ANULOWANE);
        verifyNoInteractions(eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({"8000, 7999", "8000, 8000.5", "8000, null", "cs_settled, cs_other", "pi_settled, pi_other", "blik, card"})
    void shouldRejectMismatchedAmountOrIdentifiers(String original, String replacement) {
        Payment payment = pendingPayment();
        payment.setStripeCheckoutSessionId("cs_settled");
        payment.setStripePaymentIntentId("pi_settled");
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String payload = settlementPayload("checkout.session.completed", "pln").replace(original, replacement);
        assertThatThrownBy(() -> stripeWebhookService.handleEvent(payload)).isInstanceOf(IllegalArgumentException.class);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        verifyNoInteractions(eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({"checkout.session.completed", "payment_intent.succeeded"})
    void shouldRejectMissingMethodBeforeBindingOrSettling(String eventType) {
        Payment payment = pendingPayment();
        when(paymentRepository.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String incomplete = settlementPayload(eventType, "pln").replace("\"payment_method_types\":[\"blik\"],", "");

        assertThatThrownBy(() -> stripeWebhookService.handleEvent(incomplete))
                .isInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Stripe payment method does not match the reservation");
        assertThat(payment.getStripeCheckoutSessionId()).isNull();
        assertThat(payment.getStripePaymentIntentId()).isNull();
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        verifyNoInteractions(auditLogRepository, eventPublisher, appointmentReservation);
    }

    private Payment pendingPayment() {
        var order = createGuestOrder();
        order.setOrderStatus(OrderStatus.NOWE);
        Payment payment = Payment.builder().idPayment(PAYMENT_ID).amount(new BigDecimal("80.00")).currency("PLN")
                .paymentMethod(PaymentMethod.BLIK_ONLINE).paymentStatus(PaymentStatus.OCZEKUJE_NA_PLATNOSC)
                .guestOrder(order).build();
        order.setPayment(payment);
        return payment;
    }

    private String settlementPayload(String eventType, String currency) {
        String currencyField = currency == null ? "" : "\"currency\": \"" + currency + "\",";
        String fields = eventType.startsWith("checkout.session.")
                ? "\"id\":\"cs_settled\",\"payment_intent\":\"pi_settled\",\"payment_status\":\"paid\",\"amount_total\":8000"
                : "\"id\":\"pi_settled\",\"status\":\"succeeded\",\"amount_received\":8000";
        return """
                {"type":"%s","data":{"object":{%s %s, "payment_method_types":["blik"], "metadata":{"paymentId":"15"}}}}
                """.formatted(eventType, currencyField, fields);
    }

    private Payment createRefundedPayment() {
        return Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.ZWROCONA)
                .stripePaymentIntentId("pi_test_refunded")
                .build();
    }

}
