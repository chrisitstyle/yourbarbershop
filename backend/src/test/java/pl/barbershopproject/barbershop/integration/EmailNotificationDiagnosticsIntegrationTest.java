package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import pl.barbershopproject.barbershop.payment.event.OnlinePaymentPendingEvent;
import pl.barbershopproject.barbershop.payment.link.PaymentLinkGenerator;
import pl.barbershopproject.barbershop.payment.refund.event.RefundSucceededEvent;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.order.AdminCancellationResult.ReservationType.GUEST;

/** Exercises real async listener dispatch and transaction completion with synthetic failures. */
@ExtendWith(OutputCaptureExtension.class)
class EmailNotificationDiagnosticsIntegrationTest extends BaseIntegrationTest {

    @Autowired private ApplicationEventPublisher publisher;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JavaMailSender mailSender;
    @MockitoBean private PaymentLinkGenerator linkGenerator;

    @Test
    void keepsPreparationAndTransportFailuresPrivateAfterCommit(CapturedOutput output) {
        Thread publisherThread = Thread.currentThread();
        AtomicReference<Thread> listenerThread = new AtomicReference<>();
        String recipient = "private-recipient@example.org";
        OnlinePaymentPendingEvent pending = new OnlinePaymentPendingEvent(
                71L, recipient, "private-name", LocalDateTime.of(2028, 1, 1, 10, 0),
                "private-service", BigDecimal.TEN, clock.instant());
        RefundSucceededEvent refund = new RefundSucceededEvent(
                83L, 10L, GUEST, recipient, "private-name", BigDecimal.TEN, "PLN");

        when(linkGenerator.createLink(71L)).thenAnswer(invocation -> {
            listenerThread.set(Thread.currentThread());
            throw new IllegalStateException("https://example.org/private-link",
                    new IllegalArgumentException("private-cause"));
        });
        when(mailSender.createMimeMessage()).thenThrow(new MailSendException("private-provider"));

        transactions.executeWithoutResult(status -> {
            publisher.publishEvent(pending);
            publisher.publishEvent(refund);
            status.setRollbackOnly();
        });
        transactions.executeWithoutResult(status -> {
            publisher.publishEvent(pending);
            publisher.publishEvent(refund);
            verifyNoInteractions(linkGenerator, mailSender);
        });

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getAll())
                .contains("operation=PAYMENT_LINK paymentId=71 category=NOTIFICATION_PROCESSING_FAILED",
                        "exceptionType=IllegalStateException",
                        "operation=CONFIRM_REFUND refundId=83 category=TRANSPORT_FAILED",
                        "exceptionType=MailSendException"));

        assertThat(listenerThread.get()).isNotNull().isNotSameAs(publisherThread);
        assertThat(output.getAll()).doesNotContain("private-", "SimpleAsyncUncaughtExceptionHandler");
        verify(linkGenerator).createLink(71L);
        verify(mailSender).createMimeMessage();
        verifyNoMoreInteractions(linkGenerator, mailSender);
    }
}
