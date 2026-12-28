package pl.barbershopproject.barbershop.email.listener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.email.AppointmentRescheduledEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.email.template.OrderRescheduledEmailTemplate;

import java.time.LocalDateTime;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OrderNotificationListenerTest {

    @Mock
    private EmailSenderService sender;

    @Test
    void shouldSendBothTemplateVariantsWithPolishDates() {
        var event = rescheduled("customer@example.test");
        new OrderNotificationListener(sender).rescheduled(event);

        String previous = "28 grudnia 2026, godz. 09:05";
        String start = "2 stycznia 2027, godz. 12:30";
        verify(sender).sendHtmlEmail(event.email(), OrderRescheduledEmailTemplate.subject(),
                OrderRescheduledEmailTemplate.plainText(event.service(), previous, start),
                OrderRescheduledEmailTemplate.html(event.service(), previous, start));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void shouldSkipMissingRecipient(String email) {
        new OrderNotificationListener(sender).rescheduled(rescheduled(email));
        verifyNoInteractions(sender);
    }

    private AppointmentRescheduledEvent rescheduled(String email) {
        return new AppointmentRescheduledEvent(email, "Strzyżenie",
                LocalDateTime.of(2026, 12, 28, 9, 5), LocalDateTime.of(2027, 1, 2, 12, 30));
    }
}
