package pl.barbershopproject.barbershop.payment.link;

import org.junit.jupiter.api.Test;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class PaymentLinkPaymentQueryServiceTest {

    @Test
    void missingPaymentReportsTheRequestedId() {
        var service = new PaymentLinkPaymentQueryService(mock(PaymentRepository.class));

        assertThatThrownBy(() -> service.getPayment(42L))
                .isInstanceOf(PaymentNotFoundException.class)
                .hasMessage("Nie znaleziono płatności o ID: 42");
    }
}
