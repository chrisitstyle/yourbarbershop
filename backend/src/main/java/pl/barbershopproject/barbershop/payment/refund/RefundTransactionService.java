package pl.barbershopproject.barbershop.payment.refund;

import org.springframework.context.ApplicationEventPublisher;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Manages transactional persistence and concurrency control for refunds.
 */
@Service
@RequiredArgsConstructor
public class RefundTransactionService {

    private static final String INVALID_AMOUNT_OR_CURRENCY = "Invalid payment amount or currency";

    private final PaymentRepository paymentRepository;
    private final PaymentRefundRepository paymentRefundRepository;
    private final Clock clock;
    private final EntityManager em;
    private final LateRefundAudit audit;
    private final ApplicationEventPublisher events;

    @Transactional
    public RefundReservation reserveFullRefund(Long paymentId) {
        Payment payment = paymentRepository
                .findForUpdateByIdPayment(paymentId)
                .orElseThrow(PaymentNotFoundException::new);

        long amountInMinorUnits = validateRefundEligibility(payment);

        if (paymentRefundRepository.existsByPayment_IdPayment(paymentId)) {
            throw new RefundAlreadyExistsException();
        }

        PaymentRefund savedRefund = persistReservation(payment, null);
        return new RefundReservation(savedRefund.getIdPaymentRefund(), payment.getStripePaymentIntentId(),
                amountInMinorUnits, payment.getCurrency(), savedRefund.getIdempotencyKey());
    }

    /** Caller holds the payment write lock and has validated the applicable refund policy. */
    @Transactional(propagation = Propagation.MANDATORY)
    PaymentRefund persistReservation(Payment payment, Long incidentId) {
        PaymentRefund refund = PaymentRefund.builder()
                .lateCaptureId(incidentId)
                .payment(payment)
                .idempotencyKey(UUID.randomUUID().toString())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .refundStatus(RefundStatus.REQUESTED)
                .requestedAt(Instant.now(clock))
                .build();

        AppointmentCalendarChangedEvent.payment(events, payment);
        return paymentRefundRepository.saveAndFlush(refund);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markReconciliationRequired(Long refundId, long observedVersion) {
        markReconciliationRequired(refundId, observedVersion, "Stripe refund outcome requires reconciliation");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markReconciliationRequired(Long refundId, long observedVersion, String reason) {
        PaymentRefund paymentRefund = getRefundForUpdate(refundId);

        if (paymentRefund.getVersion() != observedVersion
                || paymentRefund.getRefundStatus() == RefundStatus.SUCCEEDED
                || paymentRefund.getRefundStatus() == RefundStatus.FAILED
                || paymentRefund.getRefundStatus() == RefundStatus.CANCELED) {
            return;
        }

        if (paymentRefund.getRefundStatus() != RefundStatus.RECONCILIATION_REQUIRED) {
            paymentRefund.setRefundStatus(RefundStatus.RECONCILIATION_REQUIRED);
            audit.statusChanged(paymentRefund);
        }

        paymentRefund.setFailureReason(reason);
    }

    @Transactional(readOnly = true)
    public RefundLookupTarget loadRefundForReconciliation(Long refundId) {
        PaymentRefund paymentRefund = paymentRefundRepository
                .findById(refundId)
                .orElseThrow(RefundNotFoundException::new);

        return new RefundLookupTarget(
                paymentRefund.getIdPaymentRefund(),
                paymentRefund.getRefundStatus(),
                paymentRefund.getStripeRefundId(),
                paymentRefund.getPayment().getStripePaymentIntentId(), paymentRefund.getLateCaptureId(), paymentRefund.getVersion());
    }

    /**
     * Claims a refund for a single Stripe submission.
     * The claim is committed before the external HTTP request.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<RefundReservation> claimRefundForSubmission(Long refundId) {
        PaymentRefund paymentRefund = getRefundForUpdate(refundId);

        if (paymentRefund.getRefundStatus() != RefundStatus.REQUESTED) {
            return Optional.empty();
        }

        if (!PaymentAmountConverter.isSupportedCurrency(paymentRefund.getCurrency())) {
            throw new RefundNotAllowedException(INVALID_AMOUNT_OR_CURRENCY);
        }

        if (paymentRefund.getLateCaptureId() != null) {
            if (paymentRefund.getFirstSubmissionAt() == null) paymentRefund.setFirstSubmissionAt(clock.instant());
            if (!clock.instant().isBefore(paymentRefund.submissionDeadline())) {
                return Optional.empty();
            }
            paymentRefund.setLastSubmissionAt(clock.instant());
        }
        paymentRefund.setRefundStatus(RefundStatus.SUBMITTING);
        audit.statusChanged(paymentRefund);
        em.flush(); // Include the committed claim version in the result used after the Stripe call.

        Payment payment = paymentRefund.getPayment();

        long amountInMinorUnits = PaymentAmountConverter.toMinorUnits(
                paymentRefund.getAmount(), paymentRefund.getCurrency());

        return Optional.of(new RefundReservation(
                paymentRefund.getIdPaymentRefund(),
                payment.getStripePaymentIntentId(),
                amountInMinorUnits,
                paymentRefund.getCurrency(),
                paymentRefund.getIdempotencyKey(), paymentRefund.getLateCaptureId(),
                paymentRefund.submissionDeadline(), paymentRefund.getVersion()));
    }

    public record RefundLookupTarget(
            Long refundId,
            RefundStatus refundStatus,
            String stripeRefundId,
            String paymentIntentId,
            Long lateCaptureId,
            long version
    ) {
        public RefundLookupTarget(Long refundId, RefundStatus refundStatus, String stripeRefundId, String paymentIntentId) {
            this(refundId, refundStatus, stripeRefundId, paymentIntentId, null, 0);
        }
    }

    private long validateRefundEligibility(Payment payment) {
        if (!payment.getPaymentMethod().isOnlinePayment()
                || payment.getPaymentStatus() != PaymentStatus.OPLACONA) {

            throw new RefundNotAllowedException("Only completed online payments can be refunded");
        }

        if (payment.getStripePaymentIntentId() == null
                || payment.getStripePaymentIntentId().isBlank()) {

            throw new RefundNotAllowedException("Stripe PaymentIntent is missing");
        }

        if (!PaymentAmountConverter.isSupportedCurrency(payment.getCurrency())
                || payment.getAmount() == null
                || payment.getAmount().compareTo(BigDecimal.ZERO) <= 0) {

            throw new RefundNotAllowedException(INVALID_AMOUNT_OR_CURRENCY);
        }

        try {
            return PaymentAmountConverter.toMinorUnits(payment.getAmount(), payment.getCurrency());
        } catch (ArithmeticException exception) {
            throw new RefundNotAllowedException(
                    "Payment amount cannot be represented in grosze",
                    exception);
        }
    }

    private PaymentRefund getRefundForUpdate(Long refundId) {
        paymentRefundRepository.lockPaymentForRefund(refundId);
        PaymentRefund refund = paymentRefundRepository
                .findForUpdateByIdPaymentRefund(refundId)
                .orElseThrow(RefundNotFoundException::new);
        em.refresh(refund, LockModeType.PESSIMISTIC_WRITE);
        return refund;
    }

    public record RefundReservation(
            Long refundId,
            String paymentIntentId,
            long amountInMinorUnits,
            String currency,
            String idempotencyKey,
            Long incidentId,
            Instant safeUntil,
            Long claimVersion
    ) {
        public RefundReservation(Long refundId, String paymentIntentId, long amountInMinorUnits, String currency, String key) {
            this(refundId, paymentIntentId, amountInMinorUnits, currency, key, null, null, null);
        }
    }
}
