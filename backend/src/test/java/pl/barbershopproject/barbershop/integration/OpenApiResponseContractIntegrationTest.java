package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/** Validates actual JSON responses, including historical records with missing links, against OpenAPI. */
class OpenApiResponseContractIntegrationTest extends BaseIntegrationTest {

    private static final String GUEST_BOOKING = """
            {"offerId":%d,"start":"%sT%s:00","sendConfirmation":false,
             "customer":{"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700"}}
            """;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CacheManager cacheManager;

    private MockMvc mockMvc;
    private JsonNode document;
    private long adminId;
    private long customerId;
    private long offerId;
    private LocalDate visitDay;

    @BeforeEach
    void setUp() throws Exception {
        // Orders inserted with SQL do not invalidate a list cached by an earlier test class.
        Objects.requireNonNull(cacheManager.getCache("orders")).clear();
        adminId = queryForId("SELECT id_user FROM user WHERE email = 'admin@test.com'");
        customerId = queryForId("SELECT id_user FROM user WHERE email = 'johndoe@example.com'");
        offerId = queryForId("SELECT MAX(id_offer) FROM offer");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").with(as(adminId, "admin@test.com", Role.ADMIN))).build();
        document = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsByteArray());
        // The fixed clock points to a Friday, so this Thursday is an open day in the next month.
        visitDay = LocalDate.now(clock.withZone(BUSINESS_ZONE)).plusDays(20);
    }

    @Test
    void historicalOrdersWithMissingLinksMatchTheSchemas() throws Exception {
        insertOrder(customerId, "10:00");
        long unlinkedOrderId = insertOrder(null, "12:00");
        long guestOrderId = insertGuestOrder();

        JsonNode order = assertDocumented("/orders/{idOrder}", get("/orders/{id}", unlinkedOrderId));
        assertThat(order.get("user").isNull()).isTrue();
        assertThat(order.at("/offer/idOffer").isNull()).isTrue();
        assertThat(order.get("paymentStatus").isNull()).isTrue();

        JsonNode guestOrder = assertDocumented("/guestorders/{idGuestOrder}", get("/guestorders/{id}", guestOrderId));
        assertThat(guestOrder.get("email").isNull()).isTrue();

        assertThat(assertDocumented("/orders", get("/orders")).size()).isEqualTo(2);
        assertThat(assertDocumented("/guestorders", get("/guestorders")).size()).isEqualTo(1);

        JsonNode profile = assertDocumented("/users/{idUser}", get("/users/{id}", customerId));
        assertThat(profile.get("userOrders").size()).isEqualTo(1);
        assertDocumented("/users", get("/users"));
        assertDocumented("/users/me", get("/users/me"));
    }

    @Test
    void calendarResponsesMatchTheSchemas() throws Exception {
        long unlinkedOrderId = insertOrder(null, "12:00");
        long guestOrderId = insertGuestOrder();

        JsonNode unlinked = assertDocumented("/admin/appointments/calendar/{type}/{id}",
                get("/admin/appointments/calendar/order/{id}", unlinkedOrderId));
        assertThat(unlinked.at("/customer/firstName").isNull()).isTrue();
        assertThat(unlinked.at("/customer").propertyNames())
                .containsExactly("firstName", "lastName", "phone", "email");
        JsonNode guest = assertDocumented("/admin/appointments/calendar/{type}/{id}",
                get("/admin/appointments/calendar/guest-order/{id}", guestOrderId));
        assertThat(guest.at("/customer/phone").asString()).isEqualTo("500600700");

        JsonNode calendar = assertDocumented("/admin/appointments/calendar", get("/admin/appointments/calendar")
                .param("from", visitDay.toString()).param("to", visitDay.plusDays(1).toString()));
        assertThat(calendar.get("appointments").size()).isEqualTo(2);
        JsonNode search = assertDocumented("/admin/appointments/calendar/search",
                json(HttpMethod.POST, "/admin/appointments/calendar/search", """
                        {"from":"%s","to":"%s","query":null,"includeCancelled":null,"appointmentStatus":null,
                         "paymentStatus":null,"paymentMethod":null,"serviceName":null}
                        """.formatted(visitDay, visitDay.plusDays(1))));
        assertThat(search.get("appointments").size()).isEqualTo(2);
    }

    @Test
    void availabilityResponsesMatchTheSchemas() throws Exception {
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        assertDocumented("/appointments/availability", get("/appointments/availability")
                .param("offerId", Long.toString(offerId)).param("date", visitDay.toString()));

        JsonNode month = assertDocumented("/appointments/availability/monthly", monthlyAvailability(today, false));
        assertThat(month.has("nextAvailability")).isFalse();
        JsonNode monthWithNext = assertDocumented("/appointments/availability/monthly",
                monthlyAvailability(today, true));
        assertThat(monthWithNext.at("/nextAvailability/slot").isObject()).isTrue();

        JsonNode units = assertDocumented("/admin/appointments/availability",
                get("/admin/appointments/availability").param("date", visitDay.toString()));
        assertThat(units.get("offerId").isNull()).isTrue();
        assertThat(units.get("nearest").isNull()).isTrue();
        JsonNode nearest = assertDocumented("/admin/appointments/availability",
                get("/admin/appointments/availability").param("date", visitDay.toString())
                        .param("offerId", Long.toString(offerId)).param("includeNext", "true"));
        assertThat(nearest.get("nearest").isObject()).isTrue();
        assertDocumented("/payments/link/hold", get("/payments/link/hold"));
    }

    @Test
    void bookingLifecycleMatchesTheSchemas() throws Exception {
        JsonNode created = assertDocumented("/admin/appointments", json(HttpMethod.POST, "/admin/appointments",
                GUEST_BOOKING.formatted(offerId, visitDay, "09:00")));
        long guestOrderId = Long.parseLong(created.get("id").asString().substring("guest-order:".length()));

        String reschedulePath = "/admin/appointments/{type}/{id}/reschedule";
        String rescheduleUrl = "/admin/appointments/guest-order/" + guestOrderId + "/reschedule";
        JsonNode alternatives = assertDocumented(reschedulePath + "/availability",
                get(rescheduleUrl + "/availability").param("date", visitDay.toString()));
        assertThat(alternatives.get("nearest").isNull()).isTrue();

        JsonNode moved = assertDocumented(reschedulePath, json(HttpMethod.POST, rescheduleUrl, """
                {"newStart":"%sT11:00:00","expectedVersion":%d,"sendNotification":false}
                """.formatted(visitDay, alternatives.get("version").asLong())));

        JsonNode cancelled = assertDocumented("/admin/guest-orders/{guestOrderId}/cancel",
                json(HttpMethod.POST, "/admin/guest-orders/" + guestOrderId + "/cancel", "")
                        .param("expectedVersion", moved.get("version").asString()));
        assertThat(cancelled.get("refund").isNull()).isTrue();
        assertDocumented("/admin/audit-logs", get("/admin/audit-logs"));
    }

    @Test
    void publicBookingAndCatalogueResponsesMatchTheSchemas() throws Exception {
        JsonNode booking = assertDocumented("/orders", json(HttpMethod.POST, "/orders", """
                {"idOffer":%d,"visitDate":"%sT10:00:00","paymentMethod":"GOTOWKA"}
                """.formatted(offerId, visitDay)).with(as(customerId, "johndoe@example.com", Role.USER)));
        assertThat(booking.get("checkoutUrl").isNull()).isTrue();

        assertDocumented("/offers", json(HttpMethod.POST, "/offers", """
                {"kind":"Strzyżenie","cost":80.00,"durationMinutes":35,"bufferMinutes":null}
                """));
        assertDocumented("/offers", get("/offers"));
        assertDocumented("/admin/appointments/customers/search",
                json(HttpMethod.POST, "/admin/appointments/customers/search", "{\"query\":\"John\"}"));
    }

    /** Reads persisted financial records only, without contacting Stripe. */
    @Test
    void refundAndIncidentResponsesMatchTheSchemas() throws Exception {
        long orderId = insertOrder(customerId, "10:00");
        jdbc.update("""
                INSERT INTO payment (id_order, payment_method, payment_status, amount, currency, created_at,
                    checkout_review_due_at)
                VALUES (?, 'KARTA_ONLINE', 'OCZEKUJE_NA_PLATNOSC', 25.50, 'PLN', NOW(6), NOW(6))
                """, orderId);
        long paymentId = queryForId("SELECT MAX(id_payment) FROM payment");
        jdbc.update("""
                INSERT INTO payment_refund (id_payment, idempotency_key, amount, currency, refund_status, requested_at)
                VALUES (?, 'schema-contract', 25.50, 'PLN', 'REQUESTED', NOW(6))
                """, paymentId);
        long refundId = queryForId("SELECT MAX(id_payment_refund) FROM payment_refund");

        JsonNode refund = assertDocumented("/admin/refunds/{refundId}", get("/admin/refunds/{id}", refundId));
        assertThat(refund.get("completedAt").isNull()).isTrue();
        JsonNode refunds = assertDocumented("/admin/refunds", get("/admin/refunds"));
        assertThat(refunds.get("content").size()).isEqualTo(1);

        assertDocumented("/admin/checkout-incidents", get("/admin/checkout-incidents"));
        JsonNode checkout = assertDocumented("/admin/checkout-incidents/{id}",
                get("/admin/checkout-incidents/{id}", paymentId));
        assertThat(checkout.get("detectedAt").isNull()).isTrue();

        // A missing payment leaves every linked field of the capture incident empty.
        jdbc.update("""
                INSERT INTO audit_logs (actor_email, action, entity_type, entity_id, details)
                VALUES ('SYSTEM', 'PAYMENT_CAPTURE_REQUIRES_REVIEW', 'ORDER', '999999', '{"paymentId": 999999}')
                """);
        long incidentId = queryForId("SELECT MAX(id) FROM audit_logs");
        JsonNode incidents = assertDocumented("/admin/payment-incidents/late-payments",
                get("/admin/payment-incidents/late-payments").param("reservationType", "ORDER"));
        assertThat(incidents.get("items").size()).isEqualTo(1);
        JsonNode incident = assertDocumented("/admin/payment-incidents/late-payments/{incidentId}",
                get("/admin/payment-incidents/late-payments/{id}", incidentId));
        assertThat(incident.get("paymentStatus").isNull()).isTrue();
    }

    @Test
    void omittedNotificationFlagsAreRejected() throws Exception {
        String booking = GUEST_BOOKING.formatted(offerId, visitDay, "09:00");
        assertThat(perform(json(HttpMethod.POST, "/admin/appointments",
                booking.replace("\"sendConfirmation\":false,", ""))).getResponse().getStatus()).isEqualTo(400);

        JsonNode created = assertDocumented("/admin/appointments",
                json(HttpMethod.POST, "/admin/appointments", booking));
        String rescheduleUrl = "/admin/appointments/" + created.get("id").asString().replace(':', '/') + "/reschedule";
        assertThat(perform(json(HttpMethod.POST, rescheduleUrl, """
                {"newStart":"%sT11:00:00","expectedVersion":0}
                """.formatted(visitDay))).getResponse().getStatus()).isEqualTo(400);
    }

    /** Performs a successful request and compares its body with the schema documented for that status. */
    private JsonNode assertDocumented(String documentedPath, MockHttpServletRequestBuilder requestBuilder)
            throws Exception {
        MvcResult result = perform(requestBuilder);
        MockHttpServletResponse response = result.getResponse();
        String method = result.getRequest().getMethod().toLowerCase(Locale.ROOT);
        String label = method + " " + documentedPath;
        assertThat(response.getStatus()).as("%s: %s", label, response.getContentAsString()).isBetween(200, 299);

        JsonNode content = document.path("paths").path(documentedPath).path(method)
                .path("responses").path(Integer.toString(response.getStatus())).path("content");
        assertThat(content.size()).as("%s %d content", label, response.getStatus()).isPositive();
        JsonNode schema = content.values().iterator().next().get("schema");

        JsonNode documentedHeaders = document.path("paths").path(documentedPath).path(method)
                .path("responses").path(Integer.toString(response.getStatus())).path("headers");
        assertThat(documentedHeaders.has("Location")).as(label).isEqualTo(response.containsHeader("Location"));
        assertThat(documentedHeaders.has("X-Total-Count")).as(label)
                .isEqualTo(response.containsHeader("X-Total-Count"));
        // Spring Security adds its own Cache-Control value unless the controller sets one.
        assertThat(documentedHeaders.has("Cache-Control")).as(label)
                .isEqualTo("no-store".equals(response.getHeader("Cache-Control")));

        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(new OpenApiSchemaValidator(document).validate(body, schema, label)).isEmpty();
        return body;
    }

    private MvcResult perform(MockHttpServletRequestBuilder requestBuilder) throws Exception {
        return mockMvc.perform(requestBuilder).andReturn();
    }

    private MockHttpServletRequestBuilder json(HttpMethod method, String url, String body) {
        return request(method, url).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder monthlyAvailability(LocalDate day, boolean includeNext) {
        return get("/appointments/availability/monthly").param("offerId", Long.toString(offerId))
                .param("month", YearMonth.from(day).toString()).param("includeNext", Boolean.toString(includeNext));
    }

    private static RequestPostProcessor as(long userId, String email, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, email, "", role);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private long insertOrder(Long userId, String time) {
        jdbc.update("""
                INSERT INTO user_order (id_user, id_offer, order_date, visit_date, order_status,
                    booked_offer_name, booked_offer_price)
                VALUES (?, ?, NOW(), ?, 'NOWE', 'Strzyżenie', 25.50)
                """, userId, userId == null ? null : offerId, visitDay + " " + time);
        return queryForId("SELECT MAX(id_order) FROM user_order");
    }

    private long insertGuestOrder() {
        jdbc.update("""
                INSERT INTO guest_order (firstname, lastname, phonenumber, order_date, visit_date, order_status,
                    booked_offer_name, booked_offer_price)
                VALUES ('Anna', 'Nowak', '500600700', NOW(), ?, 'NOWE', 'Strzyżenie', 25.50)
                """, visitDay + " 14:00");
        return queryForId("SELECT MAX(id_guest_order) FROM guest_order");
    }

    private long queryForId(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
