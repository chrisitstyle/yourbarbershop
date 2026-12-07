package pl.barbershopproject.barbershop.payment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentAmountConverterTest {

    @ParameterizedTest
    @CsvSource({
            "100, 10000", "49.99, 4999", "0.01, 1", "10.1, 1010", "10.000, 1000",
            "0, 0", "-1.23, -123",
            "92233720368547758.07, 9223372036854775807",
            "-92233720368547758.08, -9223372036854775808"
    })
    void shouldConvertPlnToExactGrosze(BigDecimal amount, long expectedGrosze) {
        assertThat(PaymentAmountConverter.toMinorUnits(amount, "pLn")).isEqualTo(expectedGrosze);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.001", "92233720368547758.08", "-92233720368547758.09"})
    void shouldRejectAmountsThatCannotBeRepresentedExactly(BigDecimal amount) {
        assertThatThrownBy(() -> PaymentAmountConverter.toMinorUnits(amount, "PLN"))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void shouldRejectMissingAmount() {
        assertThatThrownBy(() -> PaymentAmountConverter.toMinorUnits(null, "PLN"))
                .isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "EUR", " PLN "})
    void shouldRejectMissingOrUnsupportedCurrency(String currency) {
        assertThatThrownBy(() -> PaymentAmountConverter.toMinorUnits(BigDecimal.ONE, currency))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only PLN is supported");
    }
}
