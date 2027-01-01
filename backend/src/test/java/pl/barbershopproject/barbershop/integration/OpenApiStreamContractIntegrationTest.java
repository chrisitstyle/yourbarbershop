package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Compares the documented calendar stream with events received from a live connection. */
class OpenApiStreamContractIntegrationTest extends BaseIntegrationTest {

    private static final String STREAM_PATH = "/admin/appointments/calendar/stream";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtService jwtService;

    private MockMvc mockMvc;
    private JsonNode operation;
    private String authorization;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        operation = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse()
                .getContentAsByteArray()).get("paths").get(STREAM_PATH).get("get");
        long adminId = queryForNumber("SELECT id_user FROM user WHERE email = 'admin@test.com'");
        authorization = "Bearer " + jwtService.generateAccessToken(
                new UserPrincipal(adminId, "admin@test.com", "", Role.ADMIN));
    }

    @Test
    void documentsTextEventsAndEmptyAlternatives() {
        assertThat(operation.get("responses").propertyNames())
                .containsExactlyInAnyOrder("200", "204", "401", "403", "429");
        JsonNode content = operation.at("/responses/200/content");
        assertThat(content.propertyNames()).containsExactly("text/event-stream");
        assertThat(content.get("text/event-stream").at("/schema/type").asString()).isEqualTo("string");
        assertThat(content.get("text/event-stream").get("examples").propertyNames())
                .containsExactlyInAnyOrder("ready", "heartbeat", "appointment-changed", "resync");
        for (String status : List.of("204", "401", "403", "429")) {
            JsonNode response = operation.get("responses").get(status);
            assertThat(response.has("content")).as(status).isFalse();
            assertThat(response.has("headers")).as(status).isFalse();
        }
        assertThat(operation.has("parameters")).isFalse();
    }

    @Test
    @Timeout(30)
    void exampleEventsMatchTheLiveStream() throws Exception {
        MvcResult connection = mockMvc.perform(get(STREAM_PATH).header(HttpHeaders.AUTHORIZATION, authorization))
                .andReturn();
        try {
            assertExamplesMatch(connection.getResponse());
        } finally {
            // Releases the connection slot held by the application context shared between tests.
            Objects.requireNonNull(connection.getRequest().getAsyncContext()).complete();
        }
    }

    private void assertExamplesMatch(MockHttpServletResponse stream) throws Exception {
        assertThat(stream.getStatus()).isEqualTo(200);
        assertThat(stream.getContentType()).isEqualTo("text/event-stream");
        JsonNode headers = operation.at("/responses/200/headers");
        for (String header : List.of(HttpHeaders.CACHE_CONTROL, "X-Accel-Buffering")) {
            assertThat(stream.getHeader(header)).isEqualTo(headers.get(header).at("/schema/example").asString());
        }
        assertThat(awaitEvent(stream, "ready")).isEqualTo(example("ready"));

        rescheduleNewBooking();
        List<String> actual = awaitEvent(stream, "RESCHEDULED").lines().toList();
        List<String> documented = example("appointment-changed").lines().toList();
        assertThat(actual.getFirst()).isEqualTo(documented.getFirst());
        assertThat(actual.get(2)).matches("id:[0-9a-f-]{36}");
        assertThat(documented.get(2)).matches("id:[0-9a-f-]{36}");
        assertSameStructure(eventData(documented), eventData(actual));

        long customerId = queryForNumber("SELECT id_user FROM user WHERE email = 'johndoe@example.com'");
        send(HttpMethod.PUT, "/users/" + customerId, "customer-update", """
                {"firstname":"John","lastname":"Changed","email":"johndoe@example.com"}
                """, 200);
        assertThat(awaitEvent(stream, "resync")).isEqualTo(example("resync"));
    }

    private void rescheduleNewBooking() throws Exception {
        long offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        // The fixed clock points to a Friday, so this Thursday is an open day.
        LocalDate visitDay = LocalDate.now(clock.withZone(BUSINESS_ZONE)).plusDays(20);
        MockHttpServletResponse booking = send(HttpMethod.POST, "/admin/appointments", "stream-booking", """
                {"offerId":%d,"start":"%sT10:00:00","sendConfirmation":false,
                 "customer":{"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700"}}
                """.formatted(offerId, visitDay), 201);
        String location = Objects.requireNonNull(booking.getHeader(HttpHeaders.LOCATION));
        send(HttpMethod.POST, location.replace("/calendar/", "/") + "/reschedule", "stream-move", """
                {"newStart":"%sT12:00:00","expectedVersion":0,"sendNotification":false}
                """.formatted(visitDay), 200);
    }

    private MockHttpServletResponse send(HttpMethod method, String path, String key, String body, int expectedStatus)
            throws Exception {
        MockHttpServletResponse response = mockMvc.perform(request(method, path)
                .header(HttpHeaders.AUTHORIZATION, authorization).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expectedStatus);
        return response;
    }

    /** Waits for a complete event containing the text. The test timeout bounds the wait. */
    private static String awaitEvent(MockHttpServletResponse stream, String text) throws Exception {
        while (true) {
            String received = stream.getContentAsString();
            int completeLength = received.lastIndexOf("\n\n") + 1;
            for (String event : received.substring(0, completeLength).split("\n\n")) {
                if (event.contains(text)) {
                    return event.stripTrailing() + "\n\n";
                }
            }
            Thread.sleep(50);
        }
    }

    private String example(String name) {
        return operation.at("/responses/200/content").get("text/event-stream").get("examples").get(name)
                .get("value").asString();
    }

    private JsonNode eventData(List<String> eventLines) {
        return objectMapper.readTree(eventLines.get(1).substring("data:".length()));
    }

    private static void assertSameStructure(JsonNode documented, JsonNode actual) {
        assertThat(actual.getNodeType()).isEqualTo(documented.getNodeType());
        assertThat(actual.propertyNames()).containsExactlyElementsOf(documented.propertyNames());
        for (String name : documented.propertyNames()) {
            assertSameStructure(documented.get(name), actual.get(name));
        }
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
