package pl.barbershopproject.barbershop.payment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.payment.exception.UnsupportedPaymentAmountException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Checks the BLIK amount range separately from the currency and from other payment methods. */
class PaymentCheckoutRequestTest {

    @ParameterizedTest
    @ValueSource(strings = {"2", "2.00", "2.001", "999999.99", "999999.990"})
    void blikAmountWithinTheRangeIsKeptUnchanged(BigDecimal amount) {
        assertThat(checkoutRequest(PaymentMethod.BLIK_ONLINE, amount, "PLN").amount()).isEqualTo(amount);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-2.00", "0", "1.99", "1.999", "999999.991", "1000000.00"})
    void blikAmountOutsideTheRangeIsRejected(BigDecimal amount) {
        assertThatThrownBy(() -> checkoutRequest(PaymentMethod.BLIK_ONLINE, amount, "PLN"))
                .isInstanceOf(UnsupportedPaymentAmountException.class)
                .hasMessage("Kwota płatności BLIK musi mieścić się w zakresie 2,00–999 999,99 PLN");
    }

    @ParameterizedTest
    @CsvSource({"KARTA_ONLINE, 1.99", "KARTA_ONLINE, 1000000.00", "GOTOWKA, 1.99", "KARTA_NA_MIEJSCU, 1000000.00"})
    void otherPaymentMethodsHaveNoAmountRange(PaymentMethod paymentMethod, BigDecimal amount) {
        assertThat(checkoutRequest(paymentMethod, amount, "PLN").amount()).isEqualTo(amount);
    }

    @Test
    void unsupportedCurrencyIsReportedBeforeTheAmount() {
        BigDecimal unsupportedAmount = new BigDecimal("1.99");

        assertThatThrownBy(() -> checkoutRequest(PaymentMethod.BLIK_ONLINE, unsupportedAmount, "EUR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only PLN is supported");
    }

    private static PaymentCheckoutRequest checkoutRequest(
            PaymentMethod paymentMethod, BigDecimal amount, String currency) {
        return new PaymentCheckoutRequest(1L, paymentMethod, PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                "checkout-key", amount, currency, "Haircut");
    }
}
