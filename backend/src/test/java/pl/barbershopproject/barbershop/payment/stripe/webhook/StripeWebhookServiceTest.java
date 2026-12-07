package pl.barbershopproject.barbershop.payment.stripe.webhook;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities.createGuestOrder;

@ExtendWith(MockitoExtension.class)
class StripeWebhookServiceTest {

    private static final Long PAYMENT_ID = 15L;
    private static final String PAYMENT_INTENT_ID = "pi_test_failed_123";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private AppointmentAvailabilityService appointmentAvailabilityService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private StripeWebhookService stripeWebhookService;

    @BeforeEach
    void setUp() {
        stripeWebhookService = new StripeWebhookService(
                new ObjectMapper(),
                paymentRepository,
                appointmentAvailabilityService,
                eventPublisher,
                Clock.fixed(Instant.parse("2026-01-16T12:00:00Z"), ZoneOffset.UTC)
        );
    }

    @Test
    void shouldKeepPaymentPending_WhenPaymentIntentFails() {
        // given
        Payment payment = Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OCZEKUJE_NA_PLATNOSC)
                .build();

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
                {
                  "type": "payment_intent.payment_failed",
                  "data": {
                    "object": {
                      "id": "pi_test_failed_123",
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
                .isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);

        assertThat(payment.getStripePaymentIntentId())
                .isEqualTo(PAYMENT_INTENT_ID);

        verify(paymentRepository).findById(PAYMENT_ID);
        verify(paymentRepository).save(payment);
        verifyNoInteractions(
                appointmentAvailabilityService,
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

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
                {
                  "type": "payment_intent.payment_failed",
                  "data": {
                    "object": {
                      "id": "pi_test_failed_123",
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

        verify(paymentRepository).findById(PAYMENT_ID);
        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(
                appointmentAvailabilityService,
                eventPublisher
        );
    }


    @Test
    void shouldNotRestoreRefundedPayment_WhenPaymentIntentSucceeded() {
        Payment payment = createRefundedPayment();

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        String payload = """
            {
              "type": "payment_intent.succeeded",
              "data": {
                "object": {
                  "id": "pi_test_refunded",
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
                appointmentAvailabilityService,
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
                  "id": "cs_test_refunded",
                  "payment_intent": "pi_test_refunded"
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.ZWROCONA);

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(
                appointmentAvailabilityService,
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
                  "id": "cs_test_refunded"
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        assertThat(payment.getPaymentStatus())
                .isEqualTo(PaymentStatus.ZWROCONA);

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(appointmentAvailabilityService, eventPublisher);
    }

    @Test
    void shouldNotModifyPayment_WhenPartialChargeRefundEventArrives() {
        String payload = """
            {
              "type": "charge.refunded",
              "data": {
                "object": {
                  "id": "ch_test_partial",
                  "payment_intent": "pi_test_refunded",
                  "amount": 8000,
                  "amount_refunded": 2000
                }
              }
            }
            """;

        stripeWebhookService.handleEvent(payload);

        verifyNoInteractions(
                paymentRepository,
                appointmentAvailabilityService,
                eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({
            "checkout.session.completed, PLN, eur",
            "payment_intent.succeeded, eur, PLN",
            "payment_intent.succeeded, USD, usd"
    })
    void shouldRejectSettlementInUnsupportedCurrency(String eventType, String storedCurrency, String stripeCurrency) {
        Payment payment = Payment.builder()
                .currency(storedCurrency)
                .paymentStatus(PaymentStatus.OCZEKUJE_NA_PLATNOSC)
                .build();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        String payload = settlementPayload(eventType, stripeCurrency);

        assertThatThrownBy(() -> stripeWebhookService.handleEvent(payload))
                .isInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Only PLN payments can be settled");
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OCZEKUJE_NA_PLATNOSC);
        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @ParameterizedTest
    @CsvSource({"checkout.session.completed, pLn", "payment_intent.succeeded, pln", "checkout.session.completed,"})
    void shouldSettleStoredPlnWhenStripeCurrencyIsPlnOrAbsent(String eventType, String currency) {
        var guestOrder = createGuestOrder();
        Payment payment = Payment.builder()
                .currency("PLN")
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OCZEKUJE_NA_PLATNOSC)
                .guestOrder(guestOrder)
                .build();
        guestOrder.setPayment(payment);
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));

        stripeWebhookService.handleEvent(settlementPayload(eventType, currency));

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.OPLACONA);
        verify(paymentRepository).save(payment);
    }

    private String settlementPayload(String eventType, String currency) {
        String currencyField = currency == null ? "" : "\"currency\": \"" + currency + "\",";
        return """
                {
                  "type": "%s",
                  "data": {"object": {%s "id": "stripe_id", "payment_intent": "pi_settled", "metadata": {"paymentId": "15"}}}
                }
                """.formatted(eventType, currencyField);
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
