package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Verifies pagination headers and the HTTP mapping of incident and Stripe errors. */
class AdminCheckoutIncidentControllerTest {

    private final AdminCheckoutIncidentQueryService incidentQueryService = mock(AdminCheckoutIncidentQueryService.class);
    private final AdminCheckoutIncidentController controller = new AdminCheckoutIncidentController(
            incidentQueryService, null, null);

    @Test
    void sendsFilteredCollectionSizeIndependentlyOfPageSize() {
        PageRequest page = PageRequest.of(1, 1);
        AdminCheckoutIncidentResponseDTO incident = mock(AdminCheckoutIncidentResponseDTO.class);
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(incidentQueryService.findOpenIncidents(12L, PaymentMethod.BLIK_ONLINE, page))
                .thenReturn(new PageImpl<>(List.of(incident), page, 5));

        assertThat(controller.getIncidents(1, 1, 12L, PaymentMethod.BLIK_ONLINE, response))
                .containsExactly(incident);
        assertThat(response.getHeader("X-Total-Count")).isEqualTo("5");
    }

    @Test
    void paymentWithoutPriorEscalationHasNoIncidentDetail() {
        when(incidentQueryService.findIncident(10)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.getIncidentDetails(10)).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void unknownStripeSessionIsABadRequest() {
        ProblemDetail problem = controller.stripeUnavailable(new HttpClientErrorException(HttpStatus.NOT_FOUND));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getDetail()).isEqualTo("Checkout session was not found in Stripe");
    }

    @Test
    void unavailableStripeDoesNotExposeTheUnderlyingError() {
        ProblemDetail problem = controller.stripeUnavailable(new ResourceAccessException("Connection timeout"));

        assertThat(problem.getStatus()).isEqualTo(502);
        assertThat(problem.getDetail()).isEqualTo("Stripe session verification unavailable");
    }
}
