package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUserPrincipal;

/** Verifies the secured endpoint and generated OpenAPI with the shared mock mail transport. */
class EmailEndpointIntegrationTest extends BaseIntegrationTest {

    private static final String REQUEST = """
            {"to":"client@example.com","subject":"Reminder","message":"Appointment"}
            """;

    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JavaMailSender mailSender;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void onlyAdministratorCanSubmitMail(CapturedOutput output) throws Exception {
        mockMvc.perform(post("/send-email").contentType(APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/send-email").header(AUTHORIZATION, bearerFor("johndoe@example.com"))
                        .contentType(APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isForbidden());
        verifyNoInteractions(mailSender);

        mockMvc.perform(post("/send-email").header(AUTHORIZATION, bearerFor("admin@test.com"))
                        .contentType(APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        verify(mailSender).send(any(SimpleMailMessage.class));
        verifyNoMoreInteractions(mailSender);

        assertThat(output.getAll())
                .doesNotContain("johndoe@example.com", "admin@test.com", "client@example.com", "passwordHash=", "$2a$");
    }

    @Test
    void preservesThePublicSchemaAndDocumentsSubmissionLimits() throws Exception {
        JsonNode api = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        JsonNode operation = api.at("/paths/~1send-email/post");
        assertThat(operation.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/EmailMessage");
        assertThat(operation.get("responses").propertyNames()).contains("200", "400", "401", "403", "502");
        assertThat(operation.at("/responses/200/description").asString()).contains("Inbox delivery is not guaranteed");
        assertThat(operation.at("/responses/502/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/ErrorDTO");

        JsonNode schema = api.at("/components/schemas/EmailMessage");
        assertThat(schema.get("required").values()).extracting(JsonNode::asString)
                .containsExactlyInAnyOrder("to", "subject", "message");
        JsonNode fields = schema.get("properties");
        assertThat(fields.propertyNames()).containsExactlyInAnyOrder("to", "subject", "message");
        assertThat(fields.at("/to/maxLength").asInt()).isEqualTo(254);
        assertThat(fields.at("/subject/maxLength").asInt()).isEqualTo(120);
        assertThat(fields.at("/message/maxLength").asInt()).isEqualTo(1200);
    }

    private String bearerFor(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return "Bearer " + jwtService.generateAccessToken(createUserPrincipal(user));
    }
}
