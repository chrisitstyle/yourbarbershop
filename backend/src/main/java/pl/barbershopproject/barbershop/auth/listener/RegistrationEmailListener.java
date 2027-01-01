package pl.barbershopproject.barbershop.auth.listener;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationDiagnostics;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationOperation;
import pl.barbershopproject.barbershop.email.template.RegistrationSuccessEmailTemplate;

@Component
@RequiredArgsConstructor
public class RegistrationEmailListener {

    private final EmailSenderService emailSenderService;

    /**
     * Sends the welcome message asynchronously after commit, or immediately on an
     * async worker when the event was published outside a transaction.
     *
     * @param event registration details for the welcome message
     */
    @Async
    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true
    )
    public void handleUserRegistered(UserRegisteredEvent event) {
        EmailNotificationDiagnostics.runListener(EmailNotificationOperation.REGISTRATION, () -> {
            emailSenderService.sendHtmlEmail(
                    event.email(),
                    RegistrationSuccessEmailTemplate.subject(),
                    RegistrationSuccessEmailTemplate.plainText(event.firstname()),
                    RegistrationSuccessEmailTemplate.html(event.firstname())
            );
        });
    }
}
