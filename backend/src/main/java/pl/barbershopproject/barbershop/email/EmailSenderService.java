package pl.barbershopproject.barbershop.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.email.exception.EmailRecipientUnavailableException;
import pl.barbershopproject.barbershop.email.exception.EmailSendingException;

import java.util.Locale;
import java.util.Set;

/** Submits manual administrator messages and best-effort system notifications. */
@Slf4j
@RequiredArgsConstructor
@Service
public class EmailSenderService {

    private static final Set<String> BLOCKED_RECIPIENT_DOMAINS = Set.of(
            "github.placeholder.com",
            "facebook.placeholder.com"
    );

    private final JavaMailSender javaMailSender;

    /**
     * Submits a validated plain-text message once. A transport failure can leave delivery uncertain.
     *
     * @param recipientEmail single recipient address
     * @param subject single-line subject
     * @param message plain-text body
     * @throws EmailRecipientUnavailableException if the address is missing or blocked
     * @throws EmailSendingException if the mail transport reports a failure
     */
    public void sendAdminEmail(String recipientEmail, String subject, String message) {
        if (isBlockedRecipient(recipientEmail)) {
            throw new EmailRecipientUnavailableException();
        }

        SimpleMailMessage mailMessage = new SimpleMailMessage();
        mailMessage.setTo(recipientEmail);
        mailMessage.setSubject(subject);
        mailMessage.setText(message);

        try {
            javaMailSender.send(mailMessage);
        } catch (MailException failure) {
            throw new EmailSendingException(failure);
        }
    }

    /**
     * Sends a best-effort notification without propagating mail failures to the caller.
     *
     * @param recipientEmail recipient address, skipped if missing or blocked
     * @param subject notification subject
     * @param plainText plain-text alternative
     * @param htmlContent HTML alternative
     */
    public void sendHtmlEmail(String recipientEmail, String subject, String plainText, String htmlContent) {
        if (shouldSkipEmail(recipientEmail)) {
            return;
        }

        try {
            MimeMessage mimeMessage = javaMailSender.createMimeMessage();
            MimeMessageHelper mimeMessageHelper = new MimeMessageHelper(mimeMessage, true, "UTF-8");

            mimeMessageHelper.setTo(recipientEmail);
            mimeMessageHelper.setSubject(subject);
            mimeMessageHelper.setText(plainText, htmlContent);

            javaMailSender.send(mimeMessage);
        } catch (MessagingException ex) {
            log.error("Failed to build HTML email for '{}'. Error: {}", recipientEmail, ex.getMessage());
        } catch (Exception ex) {
            log.error("Failed to send HTML email to '{}'. Error: {}", recipientEmail, ex.getMessage());
        }
    }

    private boolean shouldSkipEmail(String recipientEmail) {
        boolean recipientBlocked = isBlockedRecipient(recipientEmail);

        if (recipientBlocked) {
            log.warn("Email sending to '{}' was cancelled. The recipient is blocked.", recipientEmail);
        }

        return recipientBlocked;
    }

    /** Match only the exact placeholder domain, even when a quoted local part contains @. */
    private boolean isBlockedRecipient(String recipientEmail) {
        if (recipientEmail == null || recipientEmail.isBlank()) {
            return true;
        }

        int separatorIndex = recipientEmail.lastIndexOf('@');
        if (separatorIndex < 0) {
            return false;
        }

        String recipientDomain = recipientEmail.substring(separatorIndex + 1).toLowerCase(Locale.ROOT);
        return BLOCKED_RECIPIENT_DOMAINS.contains(recipientDomain);
    }
}
