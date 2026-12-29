package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Verifies the HTTP representation of a page and the missing-incident response. */
class AdminCheckoutIncidentControllerTest {

    private final AdminCheckoutIncidentQueryService incidentQueryService = mock(AdminCheckoutIncidentQueryService.class);
    private final AdminCheckoutIncidentController controller = new AdminCheckoutIncidentController(
            incidentQueryService, null, null);

    @Test
    void exposesFilteredCollectionSizeIndependentlyOfPageSize() {
        var page = PageRequest.of(1, 1);
        var incident = mock(AdminCheckoutIncidentResponseDTO.class);
        var response = new MockHttpServletResponse();

        when(incidentQueryService.findOpenIncidents(12L, PaymentMethod.BLIK_ONLINE, page))
                .thenReturn(new PageImpl<>(List.of(incident), page, 5));

        assertThat(controller.incidents(1, 1, 12L, PaymentMethod.BLIK_ONLINE, response)).containsExactly(incident);
        assertThat(response.getHeader("X-Total-Count")).isEqualTo("5");
        assertThat(response.getHeader("Access-Control-Expose-Headers")).isEqualTo("X-Total-Count");
    }

    @Test
    void paymentWithoutPriorEscalationHasNoIncidentDetail() {
        when(incidentQueryService.findIncident(10)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.detail(10)).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
    }
}
