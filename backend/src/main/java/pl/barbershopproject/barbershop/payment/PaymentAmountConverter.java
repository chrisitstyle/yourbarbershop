package pl.barbershopproject.barbershop.payment;

import java.math.BigDecimal;
import java.util.Objects;

public final class PaymentAmountConverter {

    public static final int PLN_FRACTION_DIGITS = 2;

    private PaymentAmountConverter() {
    }

    public static boolean isSupportedCurrency(String currency) {
        return "PLN".equalsIgnoreCase(currency);
    }

    static void requireSupportedCurrency(String currency) {
        if (!isSupportedCurrency(currency)) {
            throw new IllegalArgumentException("Only PLN is supported. Received: " + currency);
        }
    }

    public static long toMinorUnits(BigDecimal amount, String currency) {
        Objects.requireNonNull(amount, "Amount must not be null");
        requireSupportedCurrency(currency);
        return amount.movePointRight(PLN_FRACTION_DIGITS).longValueExact();
    }
}
