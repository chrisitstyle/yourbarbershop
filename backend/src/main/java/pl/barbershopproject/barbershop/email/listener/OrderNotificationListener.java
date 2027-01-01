package pl.barbershopproject.barbershop.email.listener;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationDiagnostics;
import pl.barbershopproject.barbershop.email.diagnostics.EmailNotificationOperation;
import pl.barbershopproject.barbershop.email.template.OrderConfirmationEmailTemplate;
import pl.barbershopproject.barbershop.email.template.OrderRescheduledEmailTemplate;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;

import java.time.format.DateTimeFormatter;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class OrderNotificationListener {

    private static final DateTimeFormatter POLISH_FORMATTER =
            DateTimeFormatter.ofPattern(
                    "d MMMM yyyy, 'godz.' HH:mm",
                    Locale.of("pl", "PL")
            );

    private final EmailSenderService emailSenderService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void rescheduled(AppointmentRescheduledEvent event) {
        EmailNotificationDiagnostics.runListener(EmailNotificationOperation.RESCHEDULE, () -> {
            if (event.email() == null || event.email().isBlank()) {
                return;
            }

            String previous = event.previous().format(POLISH_FORMATTER);
            String start = event.start().format(POLISH_FORMATTER);

            emailSenderService.sendHtmlEmail(
                    event.email(),
                    OrderRescheduledEmailTemplate.subject(),
                    OrderRescheduledEmailTemplate.plainText(event.service(), previous, start),
                    OrderRescheduledEmailTemplate.html(event.service(), previous, start)
            );
        });
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleOrderCreatedEvent(OrderCreatedEvent event) {
        EmailNotificationDiagnostics.runListener(EmailNotificationOperation.CONFIRM_ORDER, () -> {
            if (event.email() == null || event.email().isBlank()) {
                return;
            }

            String formattedDate = event.visitDate().format(POLISH_FORMATTER);
            String offerCost = String.valueOf(event.offerCost());

            String paymentMethod = event.paymentMethod() != null
                    ? event.paymentMethod().name()
                    : null;

            String paymentStatus = event.paymentStatus() != null
                    ? event.paymentStatus().name()
                    : null;

            emailSenderService.sendHtmlEmail(
                    event.email(),
                    OrderConfirmationEmailTemplate.subject(),
                    OrderConfirmationEmailTemplate.plainText(
                            event.firstname(),
                            formattedDate,
                            event.offerKind(),
                            offerCost,
                            paymentMethod,
                            paymentStatus
                    ),
                    OrderConfirmationEmailTemplate.html(
                            event.firstname(),
                            formattedDate,
                            event.offerKind(),
                            offerCost,
                            paymentMethod,
                            paymentStatus
                    )
            );
        });
    }
}
