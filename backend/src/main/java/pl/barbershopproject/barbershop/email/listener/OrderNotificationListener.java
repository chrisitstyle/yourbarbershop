package pl.barbershopproject.barbershop.email.listener;

import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.email.template.OrderConfirmationEmailTemplate;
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
        String subject = "Zmiana terminu wizyty";
        String message = "Usługa: " + event.service() + "\nPoprzedni termin: " + event.previous().format(POLISH_FORMATTER)
                + "\nNowy termin: " + event.start().format(POLISH_FORMATTER) + " (Europe/Warsaw)";
        emailSenderService.sendHtmlEmail(event.email(), subject, message,
                "<h2>" + subject + "</h2><p>" + org.springframework.web.util.HtmlUtils.htmlEscape(message)
                        .replace("\n", "<br>") + "</p>");
    }

    @Async // mail in other thread
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleOrderCreatedEvent(OrderCreatedEvent event) {
        if (event.email() == null || event.email().isBlank()) return;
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
    }
}
