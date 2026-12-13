package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminCheckoutIncidentControllerTest {
    private final Instant now = Instant.parse("2026-03-20T12:00:00Z");
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final AdminCheckoutIncidentController controller = new AdminCheckoutIncidentController(
            Clock.fixed(now, ZoneOffset.UTC), payments, null, null);

    @Test
    void exposesFilteredCollectionSizeIndependentlyOfPageSize() {
        var page = PageRequest.of(1, 1);
        var item = mock(PaymentRepository.CheckoutIncident.class);
        when(payments.findCheckoutIncidents(12L, PaymentMethod.BLIK_ONLINE, now.minusSeconds(48 * 3600), page))
                .thenReturn(new PageImpl<>(List.of(item), page, 5));
        var response = new MockHttpServletResponse();
        assertThat(controller.incidents(1, 1, 12L, PaymentMethod.BLIK_ONLINE, response)).containsExactly(item);
        assertThat(response.getHeader("X-Total-Count")).isEqualTo("5");
    }

    @Test
    void paymentWithoutPriorEscalationHasNoIncidentDetail() {
        assertThatThrownBy(() -> controller.detail(10)).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
    }
}
