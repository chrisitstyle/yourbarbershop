package pl.barbershopproject.barbershop.email;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import pl.barbershopproject.barbershop.auth.AuthRequest;
import pl.barbershopproject.barbershop.auth.ForgotPasswordRequest;
import pl.barbershopproject.barbershop.auth.RegisterRequest;
import pl.barbershopproject.barbershop.auth.ResetPasswordRequest;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.auth.otp.EmailLoginCodeRequest;
import pl.barbershopproject.barbershop.auth.otp.EmailLoginCodeVerifyRequest;
import pl.barbershopproject.barbershop.email.dto.EmailMessageRequestDTO;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.event.OnlinePaymentPendingEvent;
import pl.barbershopproject.barbershop.payment.refund.event.RefundSucceededEvent;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.order.AdminCancellationResult.ReservationType.GUEST;

/** Diagnostic formatting must never expand message payloads or authentication secrets. */
class EmailRedactionTest {

    @ParameterizedTest(name = "redacted payload {index}")
    @MethodSource("sensitivePayloads")
    void exposesOnlyTheType(Object payload) {
        assertThat(payload.toString()).isEqualTo(payload.getClass().getSimpleName() + "[redacted]");
    }

    private static Stream<Object> sensitivePayloads() {
        String recipient = "private@example.org";
        LocalDateTime start = LocalDateTime.of(2028, 1, 1, 10, 0);
        ResetPasswordRequest reset = new ResetPasswordRequest();
        reset.setToken("reset-token");
        reset.setNewPassword("private-password");
        reset.setConfirmPassword("private-password");

        return Stream.of(
                reset,
                new UserPrincipal(1L, recipient, "private-hash", Role.ADMIN),
                new RegisterRequest("Anna", "Test", recipient, "password", "captcha"),
                new AuthRequest(recipient, "password"),
                new UserCreationDTO("Anna", "Test", recipient, "password", "USER"),
                new ForgotPasswordRequest(recipient, "captcha"),
                new EmailLoginCodeRequest(recipient),
                new EmailLoginCodeVerifyRequest(recipient, "843127"),
                new EmailMessageRequestDTO(recipient, "subject", "message"),
                new UserRegisteredEvent(recipient, "Anna"),
                new PasswordResetRequestedEvent(recipient, "Anna", "https://example.org/reset?token=secret", 15),
                new AppointmentRescheduledEvent(recipient, "service", start, start.plusHours(1)),
                new OrderCreatedEvent(recipient, "Anna", start, "service", BigDecimal.TEN, null, null),
                new OnlinePaymentPendingEvent(7L, recipient, "Anna", start, "service", BigDecimal.TEN, Instant.EPOCH),
                new RefundSucceededEvent(8L, 9L, GUEST, recipient, "Anna", BigDecimal.TEN, "PLN")
        );
    }
}
