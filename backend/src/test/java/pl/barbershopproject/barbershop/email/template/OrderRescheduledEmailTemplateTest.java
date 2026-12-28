package pl.barbershopproject.barbershop.email.template;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderRescheduledEmailTemplateTest {

    @Test
    void shouldRenderBothDatesAndEscapeServiceOnlyInHtml() {
        String service = "Włosy & broda <premium>";
        String previous = "28 grudnia 2026, godz. 10:00";
        String start = "29 grudnia 2026, godz. 12:30";

        assertThat(OrderRescheduledEmailTemplate.subject()).isEqualTo("Zmiana terminu wizyty");
        assertThat(OrderRescheduledEmailTemplate.plainText(service, previous, start))
                .contains(service, "Poprzedni termin: " + previous, "Nowy termin: " + start, "Europe/Warsaw");
        assertThat(OrderRescheduledEmailTemplate.html(service, previous, start))
                .containsSubsequence("<!doctype html>", "YourBarbershop", "Włosy &amp; broda &lt;premium&gt;",
                        "Poprzedni termin", previous, "Nowy termin", "<strong>" + start + "</strong>",
                        "Europe/Warsaw", "To jest wiadomość automatyczna.", "</html>")
                .doesNotContain("<premium>", "%s");
    }

    @Test
    void shouldUsePlaceholderForMissingService() {
        assertThat(OrderRescheduledEmailTemplate.plainText(null, "10:00", "12:30")).contains("Usługa: -");
        assertThat(OrderRescheduledEmailTemplate.html(" ", "10:00", "12:30"))
                .containsSubsequence("Usługa", "-", "Poprzedni termin").doesNotContain("null");
    }
}
