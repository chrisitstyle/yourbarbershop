package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentRepository.CheckoutIncidentProjection;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Checks the absolute cutoff, page metadata and mapping of open and resolved incidents. */
class AdminCheckoutIncidentQueryServiceTest {

    // The Warsaw spring clock change falls inside this 48-hour interval.
    private static final Instant NOW = Instant.parse("2026-03-30T12:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-03-28T12:00:00Z");

    private final PaymentRepository paymentRepository = mock(PaymentRepository.class);
    private final AdminCheckoutIncidentQueryService queryService = new AdminCheckoutIncidentQueryService(
            paymentRepository, Clock.fixed(NOW, ZoneId.of("Europe/Warsaw")));

    @Test
    void filtersAndPageMetadataSurviveMappingAcrossTheClockChange() {
        var page = PageRequest.of(1, 1);
        var incident = mock(CheckoutIncidentProjection.class);
        when(incident.getIdPayment()).thenReturn(41L);
        when(incident.getAbsenceAvailable()).thenReturn(true);
        when(paymentRepository.findCheckoutIncidents(12L, PaymentMethod.BLIK_ONLINE, CUTOFF, page))
                .thenReturn(new PageImpl<>(List.of(incident), page, 5));

        var incidents = queryService.findOpenIncidents(12L, PaymentMethod.BLIK_ONLINE, page);

        assertThat(incidents.getTotalElements()).isEqualTo(5);
        assertThat(incidents.getNumber()).isOne();
        assertThat(incidents.getContent()).singleElement().satisfies(response -> {
            assertThat(response.idPayment()).isEqualTo(41L);
            assertThat(response.absenceAvailable()).isTrue();
        });
    }

    @Test
    void detailsRetainCaptureReferencesAndMissingLegacyDetectionTime() {
        var incident = mock(CheckoutIncidentProjection.class);
        var amount = new BigDecimal("125.50");
        when(incident.getIdPayment()).thenReturn(41L);
        when(incident.getReservationId()).thenReturn(12L);
        when(incident.getReservationType()).thenReturn("ORDER");
        when(incident.getReservationStatus()).thenReturn(OrderStatus.NOWE);
        when(incident.getPaymentMethod()).thenReturn(PaymentMethod.BLIK_ONLINE);
        when(incident.getPaymentStatus()).thenReturn(PaymentStatus.OPLACONA);
        when(incident.getAmount()).thenReturn(amount);
        when(incident.getCurrency()).thenReturn("PLN");
        when(incident.getAttemptCount()).thenReturn(2);
        when(incident.getPaymentIntentId()).thenReturn("pi_test");
        when(incident.getCaptured()).thenReturn(true);
        when(incident.getStripeCheckoutSessionId()).thenReturn("cs_test");
        when(incident.getCheckoutHoldUntil()).thenReturn(CUTOFF);
        when(incident.getCheckoutReviewDueAt()).thenReturn(NOW);
        when(incident.getCheckoutReviewReason()).thenReturn("RETRY_LIMIT");
        when(paymentRepository.findCheckoutIncident(41L, CUTOFF)).thenReturn(Optional.of(incident));

        assertThat(queryService.findIncident(41L)).contains(new AdminCheckoutIncidentResponseDTO(
                41L, 12L, "ORDER", OrderStatus.NOWE, PaymentMethod.BLIK_ONLINE, PaymentStatus.OPLACONA,
                amount, "PLN", null, 2, "pi_test", false, true, "cs_test", CUTOFF, NOW, "RETRY_LIMIT"));
    }
}
