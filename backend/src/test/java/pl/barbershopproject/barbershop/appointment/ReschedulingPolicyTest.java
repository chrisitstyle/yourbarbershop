package pl.barbershopproject.barbershop.appointment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Protects the refusal codes shared by calendar previews and reservation writes. */
class ReschedulingPolicyTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 21, 10, 0);

    @ParameterizedTest
    @CsvSource({"ANULOWANE, 1", "ZREALIZOWANE, 1", "NOWE, 0", "NOWE, -1"})
    void visitRestrictionTakesPrecedenceOverMissingPayment(OrderStatus status, int minutesFromNow) {
        String restriction = ReschedulingPolicy.restriction(
                status, NOW.plusMinutes(minutesFromNow), NOW, null, null, false);

        assertThat(restriction).isEqualTo("APPOINTMENT_NOT_FUTURE_OR_PLANNED");
    }

    @ParameterizedTest
    @CsvSource({
            "KARTA_ONLINE, OPLACONA, false,",
            "BLIK_ONLINE, OPLACONA, false,",
            "GOTOWKA, NIE_WYMAGANA, false,",
            "KARTA_NA_MIEJSCU, NIE_WYMAGANA, false,",
            "KARTA_ONLINE, OPLACONA, true, PAYMENT_NOT_ELIGIBLE",
            "KARTA_ONLINE, OCZEKUJE_NA_PLATNOSC, false, PAYMENT_NOT_ELIGIBLE",
            "GOTOWKA, OPLACONA, false, PAYMENT_NOT_ELIGIBLE",
            "GOTOWKA, , false, PAYMENT_NOT_ELIGIBLE",
            ", , false, PAYMENT_NOT_ELIGIBLE"
    })
    void futureVisitRequiresEligiblePaymentWithoutRefund(
            PaymentMethod method, PaymentStatus status, boolean hasRefund, String expectedRestriction) {
        String restriction = ReschedulingPolicy.restriction(
                OrderStatus.NOWE, NOW.plusMinutes(5), NOW, method, status, hasRefund);

        assertThat(restriction).isEqualTo(expectedRestriction);
    }

    @Test
    void onlyTheCurrentOrderVersionIsAccepted() {
        var order = mock(OrderUpdateTarget.class);
        when(order.getVersion()).thenReturn(3L);

        ReschedulingPolicy.checkVersion(order, 3L);

        assertThatThrownBy(() -> ReschedulingPolicy.checkVersion(order, 2L))
                .isInstanceOf(ReschedulingPolicy.Conflict.class)
                .hasMessage("APPOINTMENT_STALE");
    }
}
