package pl.barbershopproject.barbershop.payment.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Duration;

/** A new reservation starts before the full local online payment window can elapse. */
public class OnlinePaymentUnavailableException extends BusinessException {

    /**
     * @param requiredLeadTime configured hold duration, including any fractional seconds
     */
    public OnlinePaymentUnavailableException(Duration requiredLeadTime) {
        super("Płatność online jest dostępna dla wizyt rezerwowanych z co najmniej "
                + describeLeadTime(requiredLeadTime) + " wyprzedzeniem.");
    }

    private static String describeLeadTime(Duration leadTime) {
        if (leadTime.equals(Duration.ofMinutes(leadTime.toMinutes()))) {
            return leadTime.toMinutes() + "-minutowym";
        }

        String seconds = BigDecimal.valueOf(leadTime.toNanos(), 9).stripTrailingZeros().toPlainString();
        return seconds.replace('.', ',') + "-sekundowym";
    }
}
