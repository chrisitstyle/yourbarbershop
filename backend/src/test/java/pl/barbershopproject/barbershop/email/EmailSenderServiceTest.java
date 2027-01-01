package pl.barbershopproject.barbershop.email;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import pl.barbershopproject.barbershop.email.exception.EmailRecipientUnavailableException;
import pl.barbershopproject.barbershop.email.exception.EmailSendingException;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Separates strict administrative submission from best-effort system notifications. */
@ExtendWith(MockitoExtension.class)
class EmailSenderServiceTest {

    @Mock
    private JavaMailSender javaMailSender;

    @InjectMocks
    private EmailSenderService emailSenderService;

    @Test
    void sendsPlainTextToTheRequestedRecipient() {
        String recipientEmail = "test@example.com";
        String subject = "Test Subject";
        String message = "Test Message";

        emailSenderService.sendAdminEmail(recipientEmail, subject, message);

        SimpleMailMessage expectedMessage = new SimpleMailMessage();
        expectedMessage.setTo(recipientEmail);
        expectedMessage.setSubject(subject);
        expectedMessage.setText(message);

        verify(javaMailSender, times(1)).send(expectedMessage);
    }

    @Test
    void translatesAuthenticationFailureWithoutExposingTheCauseInTheMessage() {
        MailAuthenticationException failure = new MailAuthenticationException("SMTP diagnostic");
        doThrow(failure).when(javaMailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> emailSenderService.sendAdminEmail("client@example.com", "Subject", "Body"))
                .isInstanceOf(EmailSendingException.class)
                .hasCause(failure)
                .hasMessage("Nie udało się wysłać wiadomości e-mail.");
    }

    @Test
    void propagatesUnrelatedProgrammingErrors() {
        IllegalStateException failure = new IllegalStateException("Unexpected state");
        doThrow(failure).when(javaMailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> emailSenderService.sendAdminEmail("client@example.com", "Subject", "Body"))
                .isSameAs(failure);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " \t", "example@github.placeholder.com", "example@GitHub.Placeholder.COM",
            "example@facebook.placeholder.com", "example@FACEBOOK.PLACEHOLDER.COM",
            "\"example@local\"@github.placeholder.com"
    })
    void rejectsManualMailAndSkipsNotificationsForUnavailableRecipients(String recipientEmail) {
        assertThatThrownBy(() -> emailSenderService.sendAdminEmail(recipientEmail, "Subject", "Body"))
                .isInstanceOf(EmailRecipientUnavailableException.class);

        emailSenderService.sendHtmlEmail(recipientEmail, "Subject", "Body", "<p>Body</p>");
        verifyNoInteractions(javaMailSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "example@mygithub.placeholder.com", "example@MyFacebook.Placeholder.com",
            "example@sub.github.placeholder.com", "example@sub.facebook.placeholder.com",
            "example@github.placeholder.com.example.org"
    })
    void allowsSimilarDomainsForBothMessageTypes(String recipientEmail) throws MessagingException {
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailSenderService.sendAdminEmail(recipientEmail, "Subject", "Body");
        emailSenderService.sendHtmlEmail(recipientEmail, "Subject", "Body", "<p>Body</p>");

        SimpleMailMessage expected = new SimpleMailMessage();
        expected.setTo(recipientEmail);
        expected.setSubject("Subject");
        expected.setText("Body");
        verify(javaMailSender).send(expected);
        verify(javaMailSender).send(mimeMessage);
        assertThat(mimeMessage.getRecipients(Message.RecipientType.TO))
                .containsExactly(new InternetAddress(recipientEmail));
    }

    @Test
    void automaticNotificationsStillTolerateFailedSubmission() {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(message);
        doThrow(new MailSendException("Simulated failure")).when(javaMailSender).send(message);

        assertThatCode(() -> emailSenderService.sendHtmlEmail("client@example.com", "Subject", "Body", "<p>Body</p>"))
                .doesNotThrowAnyException();
        verify(javaMailSender).send(message);
    }
}
