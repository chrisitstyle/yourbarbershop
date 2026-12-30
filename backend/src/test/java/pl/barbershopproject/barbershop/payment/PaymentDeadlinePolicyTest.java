package pl.barbershopproject.barbershop.payment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationProperties;
import pl.barbershopproject.barbershop.payment.exception.OnlinePaymentUnavailableException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Verifies the inclusive online lead time in elapsed seconds, independent of the JVM zone. */
class PaymentDeadlinePolicyTest {

    private static final Instant NOW = Instant.parse("2026-01-16T12:00:00Z");
    private static final LocalDateTime SALON_NOW = LocalDateTime.parse("2026-01-16T13:00");
    private static final Duration HOLD = Duration.ofMinutes(15);

    @Test
    void crossingTheBoundaryDuringCreationDoesNotMoveTheDeadline() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(1));
        PaymentDeadlinePolicy policy = new PaymentDeadlinePolicy(clock, settings(HOLD));

        PaymentCreationContext payment = policy.preparePayment(PaymentMethod.KARTA_ONLINE, SALON_NOW.plus(HOLD));

        assertThat(payment.initiatedAt()).isEqualTo(NOW);
        assertThat(payment.checkoutHoldUntil()).isEqualTo(NOW.plus(HOLD));
    }

    @ParameterizedTest
    @ValueSource(longs = {60, 300, 840, 899})
    void rejectsShortOnlineLeadTime(long seconds) {
        PaymentDeadlinePolicy policy = policyAt(NOW, HOLD);

        assertThatThrownBy(() -> policy.preparePayment(PaymentMethod.KARTA_ONLINE, SALON_NOW.plusSeconds(seconds)))
                .isInstanceOf(OnlinePaymentUnavailableException.class)
                .hasMessageContaining("15-minutowym");
    }

    @ParameterizedTest
    @ValueSource(longs = {900, 901, 960, 1800})
    void acceptsTheBoundaryAndLaterStartsWithoutExtendingTheHold(long seconds) {
        PaymentDeadlinePolicy policy = policyAt(NOW, HOLD);

        PaymentCreationContext payment = policy.preparePayment(PaymentMethod.BLIK_ONLINE, SALON_NOW.plusSeconds(seconds));

        assertThat(payment.initiatedAt()).isEqualTo(NOW);
        assertThat(payment.checkoutHoldUntil()).isEqualTo(NOW.plus(HOLD));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"GOTOWKA", "KARTA_NA_MIEJSCU"})
    void onSiteMethodsHaveNoDeadline(PaymentMethod method) {
        PaymentCreationContext payment = policyAt(NOW, HOLD).preparePayment(method, SALON_NOW.plusMinutes(1));

        assertThat(payment.paymentMethod()).isEqualTo(method);
        assertThat(payment.checkoutHoldUntil()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"75,75-sekundowym", "1200,20-minutowym"})
    void configuredLeadTimeControlsTheMessageAndTheStoredDeadline(long seconds, String expectedDescription) {
        Duration hold = Duration.ofSeconds(seconds);
        PaymentDeadlinePolicy policy = policyAt(NOW, hold);
        LocalDateTime boundary = SALON_NOW.plus(hold);

        assertThat(policy.requiredLeadTime()).isEqualTo(hold);
        assertThatThrownBy(() -> policy.preparePayment(PaymentMethod.BLIK_ONLINE, boundary.minusNanos(1)))
                .isInstanceOf(OnlinePaymentUnavailableException.class)
                .hasMessageContaining(expectedDescription);
        assertThat(policy.preparePayment(PaymentMethod.BLIK_ONLINE, boundary).checkoutHoldUntil())
                .isEqualTo(NOW.plus(hold));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-01-16T22:50:00Z, 2026-01-17T00:05, 15",
            "2026-12-31T22:50:00Z, 2027-01-01T00:05, 15",
            "2026-03-29T00:50:00Z, 2026-03-29T03:05, 15",
            "2026-10-25T00:50:00Z, 2026-10-25T03:05, 75"
    })
    void usesElapsedTimeAcrossMidnightAndOffsetChanges(Instant now, LocalDateTime visitStart, long holdMinutes) {
        Duration hold = Duration.ofMinutes(holdMinutes);
        PaymentDeadlinePolicy policy = policyAt(now, hold);

        assertThat(policy.preparePayment(PaymentMethod.KARTA_ONLINE, visitStart).checkoutHoldUntil())
                .isEqualTo(now.plus(hold));
        assertThatThrownBy(() -> policy.preparePayment(PaymentMethod.KARTA_ONLINE, visitStart.minusSeconds(1)))
                .isInstanceOf(OnlinePaymentUnavailableException.class);
    }

    @Test
    void springClockJumpDoesNotGiveTheCustomerAnExtraHour() {
        PaymentDeadlinePolicy policy = policyAt(Instant.parse("2026-03-29T00:55:00Z"), HOLD);

        assertThatThrownBy(() -> policy.preparePayment(PaymentMethod.BLIK_ONLINE, LocalDateTime.parse("2026-03-29T03:05")))
                .isInstanceOf(OnlinePaymentUnavailableException.class);
    }

    private static PaymentDeadlinePolicy policyAt(Instant now, Duration hold) {
        return new PaymentDeadlinePolicy(Clock.fixed(now, ZoneOffset.UTC), settings(hold));
    }

    private static CheckoutReconciliationProperties settings(Duration hold) {
        return new CheckoutReconciliationProperties(
                hold, Duration.ofMinutes(1), 50, 6, Duration.ofMinutes(2), Duration.ofHours(1));
    }
}
