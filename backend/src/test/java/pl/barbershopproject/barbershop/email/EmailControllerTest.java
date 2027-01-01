package pl.barbershopproject.barbershop.email;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import pl.barbershopproject.barbershop.auth.oauth2.OAuth2LoginSuccessHandler;
import pl.barbershopproject.barbershop.config.JwtAuthFilter;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.email.dto.EmailMessageRequestDTO;
import pl.barbershopproject.barbershop.utils.TestClockConfig;
import pl.barbershopproject.barbershop.valkey.FixedWindowCounter;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

/** Exercises the complete manual send path up to a mock mail transport. */
@WebMvcTest(value = EmailController.class,
        excludeAutoConfiguration = {
                OAuth2ClientWebSecurityAutoConfiguration.class
        })
@AutoConfigureMockMvc(addFilters = false)
@Import({TestClockConfig.class, EmailSenderService.class})
class EmailControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JavaMailSender mailSender;

    @MockitoBean
    private JwtService jwtService;
    @MockitoBean
    private JwtAuthFilter jwtAuthFilter;
    @MockitoBean
    private OAuth2LoginSuccessHandler oAuth2LoginSuccessHandler;
    @MockitoBean
    private FixedWindowCounter fixedWindowCounter;

    @Test
    void submitsPlainTextExactlyOnce() throws Exception {
        submit("klient@example.com", "Potwierdzenie wizyty", "Twoja wizyta została potwierdzona.")
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        SimpleMailMessage expected = new SimpleMailMessage();
        expected.setTo("klient@example.com");
        expected.setSubject("Potwierdzenie wizyty");
        expected.setText("Twoja wizyta została potwierdzona.");
        verify(mailSender).send(expected);
        verifyNoMoreInteractions(mailSender);
    }

    @Test
    void reportsTransportFailureWithoutDisclosingDetailsOrRetrying() throws Exception {
        doThrow(new MailSendException("SMTP diagnostic")).when(mailSender).send(any(SimpleMailMessage.class));

        mockMvc.perform(post("/send-email").contentType(MediaType.APPLICATION_JSON).content("""
                        {"to":"client@example.com","subject":"Reminder","message":"Private body"}
                        """))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value("BAD_GATEWAY"))
                .andExpect(jsonPath("$.message").value("Nie udało się wysłać wiadomości e-mail."))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(content().string(not(containsString("SMTP"))))
                .andExpect(content().string(not(containsString("client@example.com"))))
                .andExpect(content().string(not(containsString("Private body"))));

        verify(mailSender).send(any(SimpleMailMessage.class));
        verifyNoMoreInteractions(mailSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"example@github.placeholder.com", "example@FACEBOOK.PLACEHOLDER.COM"})
    void rejectsBlockedRecipient(String recipient) throws Exception {
        mockMvc.perform(post("/send-email").contentType(MediaType.APPLICATION_JSON).content("""
                        {"to":"%s","subject":"Reminder","message":"Private body"}
                        """.formatted(recipient)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Nie można wysłać wiadomości na ten adres e-mail."))
                .andExpect(content().string(not(containsString(recipient))));
        verifyNoInteractions(mailSender);
    }

    @Test
    void rejectsMissingFieldsBeforeSending() throws Exception {
        mockMvc.perform(post("/send-email").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.to").isNotEmpty())
                .andExpect(jsonPath("$.subject").isNotEmpty())
                .andExpect(jsonPath("$.message").isNotEmpty());
        verifyNoInteractions(mailSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "\t"})
    void rejectsBlankFields(String blank) throws Exception {
        submit(blank, blank, blank)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.to").isNotEmpty())
                .andExpect(jsonPath("$.subject").isNotEmpty())
                .andExpect(jsonPath("$.message").isNotEmpty());
        verifyNoInteractions(mailSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "a@example.com,b@example.com", "a@example.com; b@example.com",
            "a@example.com b@example.com", "a@example.com\r\nBcc: other@example.com"})
    void requiresOneAddress(String recipient) throws Exception {
        submit(recipient, "Reminder", "Body")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.to").isNotEmpty());
        verifyNoInteractions(mailSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\r", "\n", "\r\n", "\u0000"})
    void rejectsHeaderControls(String control) throws Exception {
        submit("client" + control + "@example.com", "Subject" + control + "Bcc: other@example.com", "Body")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.to").isNotEmpty())
                .andExpect(jsonPath("$.subject").isNotEmpty());
        verifyNoInteractions(mailSender);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void countsUnicodeCodePointsAndPreservesBodyLineBreaks(int offset) throws Exception {
        String recipient = email(254 + offset);
        String subject = "Ż".repeat(119 + offset) + "😀";
        String body = "Ł".repeat(1196 + offset) + "\r\n😀\n";
        ResultActions response = submit(recipient, subject, body);

        if (offset > 0) {
            response.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.to").value("Przekroczono limit 254 znaków dla adresu e-mail"))
                    .andExpect(jsonPath("$.subject").value("Temat może mieć maksymalnie 120 znaków"))
                    .andExpect(jsonPath("$.message").value("Treść wiadomości może mieć maksymalnie 1200 znaków"));
            verifyNoInteractions(mailSender);
            return;
        }

        response.andExpect(status().isOk());
        SimpleMailMessage expected = new SimpleMailMessage();
        expected.setTo(recipient);
        expected.setSubject(subject);
        expected.setText(body);
        verify(mailSender).send(expected);
    }

    @Test
    void redactsRequestDetailsInDiagnostics() {
        EmailMessageRequestDTO request = new EmailMessageRequestDTO("client@example.com", "Subject", "Body");
        assertThat(request.toString()).isEqualTo("EmailMessageRequestDTO[redacted]");
    }

    private ResultActions submit(String recipient, String subject, String body) throws Exception {
        EmailMessageRequestDTO request = new EmailMessageRequestDTO(recipient, subject, body);
        return mockMvc.perform(post("/send-email").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }
}
