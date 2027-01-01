package pl.barbershopproject.barbershop.auth.listener;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationDiagnostics;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationOperation;
import pl.barbershopproject.barbershop.email.template.PasswordResetEmailTemplate;

@Component
@RequiredArgsConstructor
public class PasswordResetEmailListener {

    private final EmailSenderService emailSenderService;

    /**
     * Sends the link asynchronously only after the issuing transaction commits.
     *
     * @param event delivery details including the single-use link
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handlePasswordResetRequested(PasswordResetRequestedEvent event) {
        EmailNotificationDiagnostics.runListener(EmailNotificationOperation.PASSWORD_RESET, () -> {
            emailSenderService.sendHtmlEmail(
                    event.email(),
                    PasswordResetEmailTemplate.subject(),
                    PasswordResetEmailTemplate.plainText(
                            event.firstname(),
                            event.resetUrl(),
                            event.expirationMinutes()
                    ),
                    PasswordResetEmailTemplate.html(
                            event.firstname(),
                            event.resetUrl(),
                            event.expirationMinutes()
                    )
            );
        });
    }
}
