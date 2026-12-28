package pl.barbershopproject.barbershop.payment.refund;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefundTransactionServiceTest {

    private static final long PAYMENT_ID = 17L;
    private static final long REFUND_ID = 23L;
    private final Clock clock = Clock.fixed(Instant.parse("2026-07-24T18:15:00Z"), ZoneOffset.UTC);

    @Mock
    private PaymentRepository payments;
    @Mock
    private PaymentRefundRepository refunds;
    private RefundTransactionService service;

    @BeforeEach
    void setUp() {
        service = new RefundTransactionService(payments, refunds, clock, Mockito.mock(EntityManager.class), Mockito.mock(LateRefundAudit.class),
                Mockito.mock(org.springframework.context.ApplicationEventPublisher.class));
    }

    @Test
    void shouldRejectMissingPayment() {
        when(payments.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserveFullRefund(PAYMENT_ID))
                .isInstanceOf(PaymentNotFoundException.class)
                .hasMessage("Payment not found");
        verifyNoInteractions(refunds);
    }

    @Test
    void shouldRejectMissingRefundDuringReconciliationLookup() {
        when(refunds.findById(REFUND_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadRefundForReconciliation(REFUND_ID))
                .isInstanceOf(RefundNotFoundException.class)
                .hasMessage("Refund not found");
    }

    @Test
    void shouldRejectMissingRefundDuringSubmissionClaim() {
        when(refunds.findForUpdateByIdPaymentRefund(REFUND_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.claimRefundForSubmission(REFUND_ID))
                .isInstanceOf(RefundNotFoundException.class)
                .hasMessage("Refund not found");
    }

    @ParameterizedTest
    @CsvSource({"GOTOWKA, OPLACONA", "KARTA_ONLINE, OCZEKUJE_NA_PLATNOSC"})
    void shouldRequireCompletedOnlinePayment(PaymentMethod method, PaymentStatus status) {
        Payment payment = givenPaidOnlinePayment();
        payment.setPaymentMethod(method);
        payment.setPaymentStatus(status);

        assertReservationRejected("Only completed online payments can be refunded");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void shouldRequirePaymentIntent(String paymentIntent) {
        givenPaidOnlinePayment().setStripePaymentIntentId(paymentIntent);

        assertReservationRejected("Stripe PaymentIntent is missing");
    }

    @ParameterizedTest
    @CsvSource(value = {"EUR, 15.00", "PLN, NULL", "PLN, 0.00", "PLN, -0.01"}, nullValues = "NULL")
    void shouldRequirePositiveAmountInPln(String currency, BigDecimal amount) {
        Payment payment = givenPaidOnlinePayment();
        payment.setCurrency(currency);
        payment.setAmount(amount);

        assertReservationRejected("Invalid payment amount or currency");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "92233720368547758.08"})
    void shouldPreserveArithmeticCauseWhenAmountCannotBeConvertedToGrosze(BigDecimal amount) {
        givenPaidOnlinePayment().setAmount(amount);

        assertThatThrownBy(() -> service.reserveFullRefund(PAYMENT_ID))
                .isInstanceOf(RefundNotAllowedException.class)
                .hasMessage("Payment amount cannot be represented in grosze")
                .hasCauseInstanceOf(ArithmeticException.class);
        verifyNoInteractions(refunds);
    }

    @Test
    void shouldReserveFullAmountAndReturnPersistedRefundDetails() {
        Payment payment = givenPaidOnlinePayment();
        when(refunds.saveAndFlush(any(PaymentRefund.class))).thenAnswer(invocation -> {
            PaymentRefund refund = invocation.getArgument(0);
            refund.setIdPaymentRefund(REFUND_ID);
            return refund;
        });

        var reservation = service.reserveFullRefund(PAYMENT_ID);

        var captor = ArgumentCaptor.forClass(PaymentRefund.class);
        verify(refunds).saveAndFlush(captor.capture());
        PaymentRefund saved = captor.getValue();
        assertThat(saved.getPayment()).isSameAs(payment);
        assertThat(saved.getAmount()).isEqualByComparingTo(payment.getAmount());
        assertThat(saved.getCurrency()).isEqualTo("PLN");
        assertThat(saved.getRefundStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(saved.getRequestedAt()).isEqualTo(clock.instant());
        assertThat(saved.getIdempotencyKey()).isNotBlank();
        assertThat(reservation).isEqualTo(new RefundTransactionService.RefundReservation(
                REFUND_ID, payment.getStripePaymentIntentId(), 1527L, "PLN", saved.getIdempotencyKey()));
    }

    private Payment givenPaidOnlinePayment() {
        Payment payment = Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OPLACONA)
                .stripePaymentIntentId("pi_test_refund")
                .currency("PLN")
                .amount(new BigDecimal("15.27"))
                .build();
        when(payments.findForUpdateByIdPayment(PAYMENT_ID)).thenReturn(Optional.of(payment));
        return payment;
    }

    private void assertReservationRejected(String message) {
        assertThatThrownBy(() -> service.reserveFullRefund(PAYMENT_ID))
                .isInstanceOf(RefundNotAllowedException.class)
                .hasMessage(message);
        verifyNoInteractions(refunds);
    }
}
