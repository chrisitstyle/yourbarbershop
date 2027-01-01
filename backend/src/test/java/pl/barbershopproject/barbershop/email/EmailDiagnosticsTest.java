package pl.barbershopproject.barbershop.email;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.auth.listener.PasswordResetEmailListener;
import pl.barbershopproject.barbershop.auth.listener.RegistrationEmailListener;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationDiagnostics;
import pl.barbershopproject.barbershop.email.listener.OrderNotificationListener;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Inspects both actual console output and the original arguments retained by Logback. */
@ExtendWith(OutputCaptureExtension.class)
class EmailDiagnosticsTest {

    private static final String RECIPIENT = "private-recipient@example.org";
    private static final String BODY = "OTP-843127 https://example.org/reset?token=private-token";
    private static final String SUBJECT = "private-subject";

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final EmailSenderService sender = new EmailSenderService(mailSender);
    private final Logger logger = (Logger) LoggerFactory.getLogger(EmailNotificationDiagnostics.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void captureEvents() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void omitsBlockedRecipient(CapturedOutput output) {
        sender.sendHtmlEmail("private-recipient@github.placeholder.com", SUBJECT, BODY, BODY);

        verifyNoInteractions(mailSender);
        assertDiagnostic(output, "RECIPIENT_UNAVAILABLE");
    }

    @Test
    void excludesNestedTransportDetails(CapturedOutput output) {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        MailSendException failure = new MailSendException("private-provider " + BODY,
                new IllegalStateException("private-password " + SUBJECT));
        failure.addSuppressed(new IllegalArgumentException(RECIPIENT));
        doThrow(failure).when(mailSender).send(message);

        sender.sendHtmlEmail(RECIPIENT, SUBJECT, BODY, BODY);

        assertDiagnostic(output, "TRANSPORT_FAILED", "MailSendException");
    }

    @Test
    void malformedAddressDoesNotLeakMimeDetails(CapturedOutput output) {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);

        sender.sendHtmlEmail("private-recipient@@example.org", SUBJECT, BODY, BODY);

        assertDiagnostic(output, "MESSAGE_PREPARATION_FAILED", AddressException.class.getSimpleName());
    }

    @Test
    void separatesAuthenticationFailures(CapturedOutput output) {
        when(mailSender.createMimeMessage()).thenThrow(new MailAuthenticationException("private-password"));

        sender.sendHtmlEmail(RECIPIENT, SUBJECT, BODY, BODY);

        assertDiagnostic(output, "AUTHENTICATION_FAILED", "MailAuthenticationException");
    }

    @Test
    void unexpectedAutomaticFailureRemainsNonFatal(CapturedOutput output) {
        when(mailSender.createMimeMessage()).thenThrow(new IllegalStateException(BODY));

        sender.sendHtmlEmail(RECIPIENT, SUBJECT, BODY, BODY);

        assertDiagnostic(output, "NOTIFICATION_PROCESSING_FAILED", "IllegalStateException");
    }

    @Test
    void listenersIdentifyTheOperationWithoutLoggingPayloads(CapturedOutput output) {
        when(mailSender.createMimeMessage()).thenThrow(new MailSendException(BODY));
        LocalDateTime start = LocalDateTime.of(2028, 1, 1, 10, 0);
        OrderNotificationListener orders = new OrderNotificationListener(sender);

        new RegistrationEmailListener(sender).handleUserRegistered(new UserRegisteredEvent(RECIPIENT, SUBJECT));
        new PasswordResetEmailListener(sender).handlePasswordResetRequested(
                new PasswordResetRequestedEvent(RECIPIENT, SUBJECT, BODY, 30));
        orders.handleOrderCreatedEvent(new OrderCreatedEvent(
                RECIPIENT, SUBJECT, start, SUBJECT, BigDecimal.TEN, null, null));
        orders.rescheduled(new AppointmentRescheduledEvent(RECIPIENT, SUBJECT, start, start.plusHours(1)));

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Email operation=REGISTRATION category=TRANSPORT_FAILED exceptionType=MailSendException",
                "Email operation=PASSWORD_RESET category=TRANSPORT_FAILED exceptionType=MailSendException",
                "Email operation=CONFIRM_ORDER category=TRANSPORT_FAILED exceptionType=MailSendException",
                "Email operation=RESCHEDULE category=TRANSPORT_FAILED exceptionType=MailSendException");
        assertThat(output.getAll()).doesNotContain("private-", "843127", "https://example.org");
    }

    @Test
    void restoresNestedContextAndClearsItBetweenTasksOnTheSameWorker() throws Exception {
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> EmailNotificationDiagnostics.runPaymentLink(71L, () -> {
                EmailNotificationDiagnostics.runRefundConfirmation(83L, () -> {
                    throw new IllegalStateException(BODY);
                });
                EmailNotificationDiagnostics.logUnavailableRecipient();
            })).get(5, TimeUnit.SECONDS);

            worker.submit(() -> sender.sendHtmlEmail(null, SUBJECT, BODY, BODY)).get(5, TimeUnit.SECONDS);
        }

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Email operation=CONFIRM_REFUND refundId=83 category=NOTIFICATION_PROCESSING_FAILED exceptionType=IllegalStateException",
                "Email operation=PAYMENT_LINK paymentId=71 category=RECIPIENT_UNAVAILABLE",
                "Email operation=SEND_HTML category=RECIPIENT_UNAVAILABLE");
        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.ERROR, Level.WARN, Level.WARN);
        assertThat(appender.list).allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
    }

    @Test
    void omitsAbsentIdentifiers() {
        EmailNotificationDiagnostics.runPaymentLink(null, EmailNotificationDiagnostics::logUnavailableRecipient);
        EmailNotificationDiagnostics.runRefundConfirmation(null, EmailNotificationDiagnostics::logUnavailableRecipient);
        EmailNotificationDiagnostics.logRefundPublicationFailure(null, new IllegalStateException(BODY));

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Email operation=PAYMENT_LINK category=RECIPIENT_UNAVAILABLE",
                "Email operation=CONFIRM_REFUND category=RECIPIENT_UNAVAILABLE",
                "Email operation=PUBLISH_REFUND category=NOTIFICATION_PUBLICATION_FAILED exceptionType=IllegalStateException");
    }

    private void assertDiagnostic(CapturedOutput output, String... expected) {
        assertThat(output.getAll()).doesNotContain("private-", "843127", "https://example.org");
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("operation=", "category=").contains(expected);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getArgumentArray()).allSatisfy(argument -> {
                assertThat(argument).isNotInstanceOf(Throwable.class);
                assertThat(String.valueOf(argument)).doesNotContain("private-", "843127", "https://example.org");
            });
        });
    }
}
