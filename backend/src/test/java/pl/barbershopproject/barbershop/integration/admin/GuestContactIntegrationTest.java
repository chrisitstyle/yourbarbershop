package pl.barbershopproject.barbershop.integration.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.email.EmailSenderService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

/** Checks guest contact validation before writes and committed values in MySQL. */
@RecordApplicationEvents
class GuestContactIntegrationTest extends BaseIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private ApplicationEvents events;
    @MockitoBean private EmailSenderService emailSender;

    private MockMvc mvc;
    private long offerId;
    private long adminId;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        offerId = jdbc.queryForObject("SELECT id_offer FROM offer WHERE kind = 'dreadlocks'", Long.class);
        adminId = jdbc.queryForObject("SELECT id_user FROM `user` WHERE email = 'admin@test.com'", Long.class);
    }

    @Test
    void rejectsOversizedPublicBookingBeforeWrites() throws Exception {
        mvc.perform(publicBooking("a".repeat(46), email(255)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$[*].fieldName").value(everyItem(is("guestOrderCreationDTO"))))
                .andExpect(jsonPath("$[*].errorMessage").value(containsInAnyOrder(
                        "Imię może zawierać maksymalnie 45 znaków",
                        "Nazwisko może zawierać maksymalnie 45 znaków",
                        "Numer telefonu może zawierać maksymalnie 45 znaków",
                        "Przekroczono limit 254 znaków dla adresu e-mail")));

        assertNoWrites();
    }

    @ParameterizedTest
    @CsvSource({"en, size must be between 0 and 45", "pl, wielkość musi należeć do zakresu od 0 do 45"})
    void keepsAdminValidationMessageAndRequestFieldName(String language, String message) throws Exception {
        mvc.perform(adminBooking("a".repeat(46), email(46)).locale(Locale.forLanguageTag(language)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$[0].fieldName").value("request"))
                .andExpect(jsonPath("$[0].errorMessage").value(message));

        assertNoWrites();
    }

    @Test
    void rejectsOversizedEditWithoutChangingTheBooking() throws Exception {
        mvc.perform(adminBooking("Anna", null)).andExpect(status().isCreated());
        List<Map<String, Object>> originalState = bookingState();
        assertThat(originalState).isNotEmpty();
        events.clear();

        mvc.perform(edit("a".repeat(46), email(255)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.firstname").value("Imię może zawierać maksymalnie 45 znaków"))
                .andExpect(jsonPath("$.lastname").value("Nazwisko może zawierać maksymalnie 45 znaków"))
                .andExpect(jsonPath("$.phonenumber").value("Numer telefonu może zawierać maksymalnie 45 znaków"))
                .andExpect(jsonPath("$.email").value("Przekroczono limit 254 znaków dla adresu e-mail"));

        assertThat(bookingState()).isEqualTo(originalState);
        assertThat(events.stream(AuditEvent.class)).isEmpty();
        assertThat(events.stream(AppointmentCalendarChangedEvent.class)).isEmpty();
        verifyNoInteractions(emailSender);
    }

    @ParameterizedTest
    @ValueSource(ints = {44, 45})
    void publicBookingAndEditPreserveUnicodeAndEmail(int length) throws Exception {
        String original = "ą".repeat(length);
        String updated = "😀".repeat(length);
        mvc.perform(publicBooking(original, email(length))).andExpect(status().isCreated());
        assertStored(original, email(length), length, 0);

        mvc.perform(edit(updated, email(length))).andExpect(status().isOk());
        assertStored(updated, email(length), length, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {44, 45})
    void adminBookingAcceptsSupplementaryCharacters(int length) throws Exception {
        String contact = "😀".repeat(length);
        mvc.perform(adminBooking(contact, email(length))).andExpect(status().isCreated());
        assertStored(contact, email(length), length, 0);
    }

    @ParameterizedTest
    @ValueSource(ints = {46, 199, 200, 201, 253, 254})
    void storesLongAddressesWithoutTruncation(int length) throws Exception {
        mvc.perform(publicBooking("Anna", email(length))).andExpect(status().isCreated());
        assertStored("Anna", email(length), 4, 0);

        String updatedEmail = "z" + email(length).substring(1);
        mvc.perform(edit("Anna", updatedEmail)).andExpect(status().isOk());
        assertStored("Anna", updatedEmail, 4, 1);
    }

    @Test
    void adminBookingAcceptsExactly254CodePoints() throws Exception {
        String address = "ą" + email(254).substring(1);
        mvc.perform(adminBooking("Anna", address)).andExpect(status().isCreated());
        assertStored("Anna", address, 4, 0);
    }

    @Test
    void rejectsOversizedAdminEmailBeforeWrites() throws Exception {
        mvc.perform(adminBooking("Anna", email(255)).locale(Locale.ENGLISH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$[0].fieldName").value("request"))
                .andExpect(jsonPath("$[0].errorMessage").value("size must be between 0 and 254"));

        assertNoWrites();
    }

    @Test
    void existingEmailCannotBeRemoved() throws Exception {
        mvc.perform(adminBooking("Anna", email(45))).andExpect(status().isCreated());
        List<Map<String, Object>> originalState = bookingState();

        mvc.perform(edit("Changed", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The existing guest email cannot be removed"));

        assertThat(bookingState()).isEqualTo(originalState);
    }

    private void assertStored(String contact, String email, int length, int version) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT firstname, lastname, phonenumber, email, version,
                       CHAR_LENGTH(firstname) AS characters_used, LENGTH(firstname) AS bytes_used
                FROM guest_order
                """);
        assertThat(row).containsEntry("firstname", contact).containsEntry("lastname", contact)
                .containsEntry("phonenumber", contact).containsEntry("email", email);
        assertThat(((Number) row.get("characters_used")).intValue()).isEqualTo(length);
        assertThat(((Number) row.get("bytes_used")).intValue())
                .isEqualTo(contact.getBytes(StandardCharsets.UTF_8).length);
        assertThat(((Number) row.get("version")).intValue()).isEqualTo(version);
    }

    @Test
    void migratedContactColumnsHaveTheExpectedCapacityAndNullability() {
        List<Map<String, Object>> columns = jdbc.queryForList("""
                SELECT COLUMN_NAME, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE, CHARACTER_SET_NAME
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'guest_order'
                  AND column_name IN ('firstname', 'lastname', 'phonenumber', 'email')
                """);
        assertThat(columns).hasSize(4);
        for (Map<String, Object> column : columns) {
            assertThat(((Number) column.get("CHARACTER_MAXIMUM_LENGTH")).intValue())
                    .isEqualTo("email".equals(column.get("COLUMN_NAME")) ? 254 : 45);
            assertThat(column.get("CHARACTER_SET_NAME")).isEqualTo("utf8mb4");
            assertThat(column.get("IS_NULLABLE")).isEqualTo("email".equals(column.get("COLUMN_NAME")) ? "YES" : "NO");
        }
    }

    @Test
    void keepsCustomerSchema() throws Exception {
        JsonNode schemas = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).at("/components/schemas");
        assertThat(schemas.at("/AdminAppointmentCreationRequest/properties/customer/$ref").asString())
                .isEqualTo("#/components/schemas/Customer");
        assertThat(schemas.at("/Customer/properties").propertyNames()).contains("type", "userId");
        assertThat(schemas.at("/Customer/properties/type/enum").values()).extracting(JsonNode::asString)
                .containsExactly("REGISTERED", "GUEST");
        for (String schema : List.of("RegisterRequest", "AuthRequest", "ForgotPasswordRequest",
                "EmailLoginCodeRequest", "EmailLoginCodeVerifyRequest", "UserCreationDTO",
                "UserProfileUpdateRequestDTO", "UserResponseDTO", "UserDTO", "GuestOrderDTO")) {
            assertThat(schemas.at("/" + schema + "/properties/email/maxLength").asInt()).as(schema).isEqualTo(254);
        }

        for (String schema : List.of("Customer", "GuestOrderCreationDTO", "GuestOrderUpdateRequestDTO")) {
            List<String> fields = schema.equals("Customer")
                    ? List.of("firstName", "lastName", "phone", "email")
                    : List.of("firstname", "lastname", "phonenumber", "email");
            JsonNode properties = schemas.path(schema).path("properties");
            for (String field : fields) {
                assertThat(properties.path(field).path("maxLength").asInt()).as(schema + "." + field)
                        .isEqualTo(field.equals("email") ? 254 : 45);
            }
            boolean emailRequired = schema.equals("GuestOrderCreationDTO");
            assertThat(schemas.path(schema).path("required").valueStream()
                    .anyMatch(field -> field.asString().equals("email"))).isEqualTo(emailRequired);
            if (!emailRequired) {
                assertThat(properties.at("/email/type").values()).extracting(JsonNode::asString)
                        .containsExactlyInAnyOrder("string", "null");
            }
        }
    }

    private MockHttpServletRequestBuilder publicBooking(String contact, String email) {
        return post("/guestorders").header("Idempotency-Key", "public-contact").contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("firstname", contact, "lastname", contact,
                        "phonenumber", contact, "email", email, "idOffer", offerId,
                        "visitDate", "2027-01-04T10:00:00", "paymentMethod", "GOTOWKA")));
    }

    private MockHttpServletRequestBuilder adminBooking(String contact, String email) {
        return post("/admin/appointments").with(admin()).header("Idempotency-Key", "admin-contact")
                .contentType(APPLICATION_JSON).content("""
                        {"offerId":%d,"start":"2027-01-04T10:00:00","sendConfirmation":false,
                         "customer":{"type":"GUEST","firstName":"%s","lastName":"%s","phone":"%s","email":%s}}
                        """.formatted(offerId, contact, contact, contact, json.writeValueAsString(email)));
    }

    private MockHttpServletRequestBuilder edit(String contact, String email) {
        Long id = jdbc.queryForObject("SELECT id_guest_order FROM guest_order", Long.class);
        return put("/guestorders/{id}", id).with(admin()).contentType(APPLICATION_JSON).content("""
                {"firstname":"%s","lastname":"%s","phonenumber":"%s","email":%s,
                 "visitDate":"2027-01-04T10:00:00","expectedVersion":0,"idOffer":%d}
                """.formatted(contact, contact, contact, json.writeValueAsString(email), offerId));
    }

    private RequestPostProcessor admin() {
        UserPrincipal principal = new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private List<Map<String, Object>> bookingState() {
        return jdbc.queryForList("""
                SELECT g.*, s.visit_date AS slot_start, s.id_appointment_slot, p.*
                FROM guest_order g JOIN appointment_slot s USING (id_guest_order)
                JOIN payment p USING (id_guest_order) ORDER BY s.visit_date
                """);
    }

    private void assertNoWrites() {
        for (String table : List.of("guest_order", "appointment_slot", "payment", "idempotency_request")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
        }
        assertThat(events.stream(AuditEvent.class)).isEmpty();
        assertThat(events.stream(AppointmentCalendarChangedEvent.class)).isEmpty();
        verifyNoInteractions(emailSender);
    }
}
