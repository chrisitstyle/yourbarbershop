package pl.barbershopproject.barbershop.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentRepository.CheckoutIncidentProjection;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/** Reads persisted Checkout incidents without contacting Stripe or claiming reconciliation work. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class AdminCheckoutIncidentQueryService {

    private final PaymentRepository paymentRepository;
    private final Clock clock;

    /**
     * Reads one page of pending payments escalated for administrator review.
     *
     * @param reservationId optional order identifier across both reservation types
     * @param paymentMethod optional payment method filter
     * @param pageable requested page and size
     * @return open incidents ordered by intervention deadline and then payment ID
     */
    public Page<AdminCheckoutIncidentResponseDTO> findOpenIncidents(
            Long reservationId, PaymentMethod paymentMethod, Pageable pageable) {
        return paymentRepository.findCheckoutIncidents(
                        reservationId, paymentMethod, calculateAbsenceCutoff(), pageable)
                .map(this::toResponseDTO);
    }

    /**
     * Looks up a payment that has entered administrator review.
     *
     * @param paymentId payment identifier
     * @return the current state even after resolution, or empty for unknown or never escalated payments
     */
    public Optional<AdminCheckoutIncidentResponseDTO> findIncident(long paymentId) {
        return paymentRepository.findCheckoutIncident(paymentId, calculateAbsenceCutoff())
                .map(this::toResponseDTO);
    }

    /** The wait starts at the original attempt. Equality with the cutoff satisfies the time requirement. */
    private Instant calculateAbsenceCutoff() {
        return clock.instant().minus(CheckoutAttemptStore.ABSENCE_WAIT);
    }

    private AdminCheckoutIncidentResponseDTO toResponseDTO(CheckoutIncidentProjection incident) {
        return new AdminCheckoutIncidentResponseDTO(
                incident.getIdPayment(),
                incident.getReservationId(),
                incident.getReservationType(),
                incident.getReservationStatus(),
                incident.getPaymentMethod(),
                incident.getPaymentStatus(),
                incident.getAmount(),
                incident.getCurrency(),
                incident.getDetectedAt(),
                incident.getAttemptCount(),
                incident.getPaymentIntentId(),
                incident.getAbsenceAvailable(),
                incident.getCaptured(),
                incident.getStripeCheckoutSessionId(),
                incident.getCheckoutHoldUntil(),
                incident.getCheckoutReviewDueAt(),
                incident.getCheckoutReviewReason()
        );
    }
}
