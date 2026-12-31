package pl.barbershopproject.barbershop.offer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercises both catalogue writes through MVC and checks committed MySQL values. */
@RecordApplicationEvents
class OfferValidationIntegrationTest extends BaseIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ApplicationEvents events;

    private MockMvc mockMvc;
    private RequestPostProcessor admin;
    private long offerId;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        offerId = jdbcTemplate.queryForObject("SELECT id_offer FROM offer WHERE kind = 'dreadlocks'", Long.class);
        long adminId = jdbcTemplate.queryForObject("SELECT id_user FROM `user` WHERE email = 'admin@test.com'", Long.class);
        UserPrincipal principal = new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN);
        admin = authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    @Test
    void rejectsFractionalGroszeBeforeCreation() throws Exception {
        int initialCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM offer", Integer.class);

        mockMvc.perform(post("/offers").with(admin).contentType(APPLICATION_JSON)
                        .content("""
                                {"kind":"Trim","cost":12.345}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.cost").value("Cena musi być wyrażona w pełnych groszach"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM offer", Integer.class)).isEqualTo(initialCount);
        assertThat(events.stream(AuditEvent.class)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"12.345", "\"12.345\"", "1000.00", "1e3", "1e2147483647", "1e-2147483647"})
    void rejectsInvalidPriceWithoutPartialUpdate(String price) throws Exception {
        mockMvc.perform(put("/offers/{id}", offerId).with(admin).contentType(APPLICATION_JSON)
                        .content("""
                                {"kind":"Changed","cost":%s,"durationMinutes":90,"bufferMinutes":15}
                                """.formatted(price)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.cost").isNotEmpty());

        assertThat(jdbcTemplate.queryForMap(
                "SELECT kind, cost, duration_minutes, buffer_minutes FROM offer WHERE id_offer = ?", offerId))
                .containsEntry("kind", "dreadlocks")
                .containsEntry("cost", new BigDecimal("25.50"))
                .containsEntry("duration_minutes", 30)
                .containsEntry("buffer_minutes", 0);
        assertThat(events.stream(AuditEvent.class)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {44, 45, 46})
    void validatesUnicodeNamesOnBothWrites(int length) throws Exception {
        String kind = "Ł".repeat(length - 1) + "😀";
        String request = """
                {"kind":"%s","cost":"12.340"}
                """.formatted(kind);

        if (length > 45) {
            String message = "Rodzaj może mieć maksymalnie 45 znaków";
            mockMvc.perform(post("/offers").with(admin).contentType(APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.kind").value(message));
            mockMvc.perform(put("/offers/{id}", offerId).with(admin).contentType(APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.kind").value(message));
            assertThat(events.stream(AuditEvent.class)).isEmpty();
            return;
        }

        byte[] response = mockMvc.perform(post("/offers").with(admin).contentType(APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray();
        long createdId = objectMapper.readTree(response).get("idOffer").asLong();
        assertStoredOffer(createdId, kind, "12.34");

        mockMvc.perform(put("/offers/{id}", offerId).with(admin).contentType(APPLICATION_JSON)
                        .content("""
                                {"kind":"%s","cost":99999e-2}
                                """.formatted(kind)))
                .andExpect(status().isOk());
        assertStoredOffer(offerId, kind, "999.99");
    }

    private void assertStoredOffer(long id, String kind, String expectedPrice) {
        assertThat(jdbcTemplate.queryForMap("SELECT kind, cost FROM offer WHERE id_offer = ?", id))
                .containsEntry("kind", kind)
                .containsEntry("cost", new BigDecimal(expectedPrice));
    }

    @Test
    void acceptsOneGroszAndReportsTheUpperBoundOnUpdate() throws Exception {
        mockMvc.perform(put("/offers/{id}", offerId).with(admin).contentType(APPLICATION_JSON)
                        .content("""
                                {"kind":"Trim","cost":1e-2}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/offers/{id}", offerId).with(admin).contentType(APPLICATION_JSON)
                        .content("""
                                {"kind":"Changed","cost":1000.00}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.cost").value("Cena nie może przekraczać 999.99 PLN"));

        assertStoredOffer(offerId, "Trim", "0.01");
    }

    @Test
    void keepsRequestSchemaNames() throws Exception {
        JsonNode api = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        String bodySchema = "/requestBody/content/application~1json/schema/$ref";

        assertThat(api.at("/paths/~1offers/post" + bodySchema).asString())
                .isEqualTo("#/components/schemas/OfferCreationDTO");
        assertThat(api.at("/paths/~1offers~1{idOffer}/put" + bodySchema).asString())
                .isEqualTo("#/components/schemas/UpdateOfferDTO");

        for (String schema : List.of("OfferCreationDTO", "UpdateOfferDTO")) {
            JsonNode fields = api.at("/components/schemas/" + schema + "/properties");
            assertThat(fields.at("/kind/maxLength").asInt()).isEqualTo(45);
            assertThat(fields.at("/cost/minimum").decimalValue()).isEqualByComparingTo("0.01");
            assertThat(fields.at("/cost/maximum").decimalValue()).isEqualByComparingTo("999.99");
            assertThat(fields.at("/cost/multipleOf").decimalValue()).isEqualByComparingTo("0.01");
        }
    }
}
