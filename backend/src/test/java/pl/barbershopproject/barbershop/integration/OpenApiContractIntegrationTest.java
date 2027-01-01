package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/** Checks the generated OpenAPI document against the published routes and client operation names. */
class OpenApiContractIntegrationTest extends BaseIntegrationTest {

    private static final String PUBLISHED_OPERATIONS = """
            DELETE /guestorders/{idGuestOrder} deleteGuestOrderById
            DELETE /offers/{idOffer} deleteOfferById
            DELETE /orders/{idOrder} deleteOrderById
            DELETE /users/{idUser} deleteUserById
            GET /admin/appointments/availability availability_2
            GET /admin/appointments/calendar calendar
            GET /admin/appointments/calendar/stream stream
            GET /admin/appointments/calendar/{type}/{id} details
            GET /admin/appointments/{type}/{id}/reschedule/availability availability_1
            GET /admin/audit-logs getAuditLogs
            GET /admin/checkout-incidents incidents
            GET /admin/checkout-incidents/{id} detail
            GET /admin/payment-incidents/late-payments list
            GET /admin/payment-incidents/late-payments/{incidentId} get
            GET /admin/refunds getRefundHistory
            GET /admin/refunds/{refundId} getRefundDetails
            GET /appointments/availability availability
            GET /appointments/availability/monthly monthlyAvailability
            GET /guestorders getAllGuestOrders
            GET /guestorders/{idGuestOrder} getGuestOrder
            GET /offers getAllOffers
            GET /offers/{idOffer} getSingleOffer
            GET /orders getAllOrders
            GET /orders/{idOrder} getSingleOrder
            GET /payments/link/hold getHoldDuration
            GET /payments/link/{token}/status getStatus
            GET /users getAllUsers
            GET /users/me getCurrentUser
            GET /users/{idUser} getSingleUser
            POST /admin/appointments create
            POST /admin/appointments/calendar/search search_1
            POST /admin/appointments/customers/search search
            POST /admin/appointments/{type}/{id}/reschedule move
            POST /admin/checkout-incidents/{id}/confirm-absence confirmAbsence
            POST /admin/checkout-incidents/{id}/verify-session verify
            POST /admin/guest-orders/{guestOrderId}/cancel cancelGuestOrder
            POST /admin/orders/{orderId}/cancel cancelRegisteredOrder
            POST /admin/payment-incidents/late-payments/{incidentId}/refund refund
            POST /auth/logout logout
            POST /auth/refresh refresh
            POST /forgot-password forgotPassword
            POST /guestorders addGuestOrder
            POST /login login
            POST /login/email-code/request requestEmailLoginCode
            POST /login/email-code/verify verifyEmailLoginCode
            POST /offers addOffer
            POST /orders addOrder
            POST /payments/link/{token}/checkout resolveCheckout
            POST /register register
            POST /reset-password resetPassword
            POST /send-email sendEmail
            POST /stripe/webhook handleStripeWebhook
            POST /users addUser
            PUT /guestorders/{idGuestOrder} updateGuestOrder
            PUT /offers/{idOffer} updateOffer
            PUT /orders/{idOrder} updateOrder
            PUT /users/{idUser} updateUser
            """;

    /** Absolute instants. All other timestamps are salon-local and have no offset. */
    private static final Set<String> RFC_3339_PROPERTIES = Set.of(
            "AdminRefundHistoryItem.requestedAt", "AdminRefundHistoryItem.completedAt",
            "AdminRefundResponse.requestedAt", "AdminRefundResponse.completedAt", "AuditLogDTO.timestamp",
            "CheckoutIncident.checkoutHoldUntil", "CheckoutIncident.checkoutReviewDueAt",
            "CheckoutIncident.detectedAt", "HoldDuration.serverTime", "LatePaymentIncident.detectedAt",
            "PaymentLinkStatusDTO.holdUntil", "PaymentLinkStatusDTO.serverTime", "StandardError.timestamp");

    /** Response fields omitted instead of being returned as null. */
    private static final Map<String, Set<String>> OPTIONAL_RESPONSE_PROPERTIES = Map.of(
            "OpeningHours", Set.of("closed", "open", "close"),
            "MonthlyAppointmentAvailability", Set.of("nextAvailability"));

    private JsonNode document;

    @BeforeEach
    void loadDocument(@Autowired WebApplicationContext context, @Autowired ObjectMapper objectMapper) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        byte[] response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        document = objectMapper.readTree(response);
    }

    @Test
    void preservesPublishedOperationsAndUniqueOperationIds() {
        Set<String> operationIds = new HashSet<>();
        Set<String> operations = new HashSet<>();

        for (String path : document.get("paths").propertyNames()) {
            JsonNode pathItem = document.get("paths").get(path);
            for (String method : pathItem.propertyNames()) {
                JsonNode operation = pathItem.get(method);
                if (!operation.has("responses")) {
                    continue;
                }

                String operationId = operation.path("operationId").asString("");
                assertThat(operationId).as("%s %s", method, path).isNotBlank();
                assertThat(operationIds.add(operationId)).as("Unique operationId %s", operationId).isTrue();
                operations.add(method.toUpperCase(Locale.ROOT) + " " + path + " " + operationId);
            }
        }

        assertThat(operations).containsExactlyInAnyOrderElementsOf(PUBLISHED_OPERATIONS.lines().toList());
    }

    @Test
    void everyOperationHasASummary() {
        for (JsonNode pathItem : document.get("paths")) {
            for (JsonNode operation : pathItem) {
                if (operation.has("responses")) {
                    assertThat(operation.path("summary").asString(""))
                            .as(operation.get("operationId").asString()).isNotBlank();
                }
            }
        }
    }

    @Test
    void localReferencesResolve() {
        for (JsonNode reference : document.findValues("$ref")) {
            String target = reference.asString();
            if (target.startsWith("#/")) {
                assertThat(document.at(target.substring(1)).isMissingNode()).as(target).isFalse();
            }
        }
    }

    @Test
    void enumExamplesMatchDeclaredValuesAndJsonTypes() {
        assertEnumExamples(document, "#");
    }

    @Test
    void separatesCalendarContactsFromTheBookingCustomer() {
        assertThat(schemas().propertyNames()).hasSize(69);
        assertThat(property("AdminAppointmentCreationRequest", "customer").get("$ref").asString())
                .isEqualTo("#/components/schemas/Customer");
        assertThat(property("AppointmentCalendarDetailsResponse", "customer").get("$ref").asString())
                .isEqualTo("#/components/schemas/AppointmentCalendarCustomerResponse");
        assertThat(schemas().at("/Customer/properties").propertyNames())
                .containsExactlyInAnyOrder("type", "userId", "firstName", "lastName", "phone", "email");
        assertThat(schemas().at("/AppointmentCalendarCustomerResponse/properties").propertyNames())
                .containsExactlyInAnyOrder("firstName", "lastName", "phone", "email");
    }

    @ParameterizedTest
    @CsvSource({
            "OfferCreationDTO, durationMinutes, 5, 180", "OfferCreationDTO, bufferMinutes, 0, 30",
            "UpdateOfferDTO, durationMinutes, 5, 180", "UpdateOfferDTO, bufferMinutes, 0, 30"
    })
    void documentsOfferTimingAsOptionalIntegers(String schema, String field, int minimum, int maximum) {
        JsonNode timing = property(schema, field);

        assertThat(textValues(timing.get("type"))).containsExactlyInAnyOrder("integer", "null");
        assertThat(timing.get("minimum").asInt()).isEqualTo(minimum);
        assertThat(timing.get("maximum").asInt()).isEqualTo(maximum);
        assertThat(timing.get("multipleOf").asDouble()).isEqualTo(5);
        assertThat(textValues(schemas().path(schema).path("required"))).containsExactlyInAnyOrder("kind", "cost");
    }

    /** A sibling type narrows the referenced schema, so a null type there rejects every object. */
    @Test
    void referencesDoNotDeclareASiblingType() {
        for (String schema : schemas().propertyNames()) {
            for (JsonNode field : schemas().get(schema).path("properties")) {
                assertThat(field.has("$ref") && field.has("type")).as("%s: %s", schema, field).isFalse();
            }
        }
        for (String nullableSchema : List.of("AdminCancellationRefundDetails", "Start", "UserInOrderDTO")) {
            assertThat(textValues(schemas().path(nullableSchema).path("type"))).as(nullableSchema)
                    .containsExactlyInAnyOrder("object", "null");
        }
    }

    @Test
    void enumsAllowNullOnlyWhenTheTypeDoes() {
        for (String schema : schemas().propertyNames()) {
            for (JsonNode field : schemas().get(schema).path("properties")) {
                if (field.has("enum")) {
                    boolean nullableType = textValues(field.get("type")).contains("null");
                    boolean nullableEnum = field.get("enum").valueStream().anyMatch(JsonNode::isNull);
                    assertThat(nullableEnum).as("%s: %s", schema, field).isEqualTo(nullableType);
                }
            }
        }
        assertThat(textValues(property("OrderDTO", "paymentStatus").get("type"))).contains("null");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/orders", "/guestorders", "/admin/appointments",
            "/admin/appointments/{type}/{id}/reschedule"})
    void idempotencyKeysCannotBeBlank(String path) {
        JsonNode key = parameterSchema(path, "post", "Idempotency-Key");

        assertThat(key.get("minLength").asInt()).isEqualTo(1);
        assertThat(key.get("maxLength").asInt()).isEqualTo(255);
        assertThat("   ").doesNotContainPattern(key.get("pattern").asString());
        assertThat("booking-1").containsPattern(key.get("pattern").asString());
    }

    @Test
    void documentsRefundAndIncidentFilters() {
        JsonNode page = parameterSchema("/admin/refunds", "get", "page");
        assertThat(page.get("type").asString()).isEqualTo("integer");
        assertThat(page.get("minimum").asInt()).isZero();
        assertThat(page.get("default").asInt()).isZero();

        JsonNode size = parameterSchema("/admin/refunds", "get", "size");
        assertThat(size.get("type").asString()).isEqualTo("integer");
        assertThat(size.get("minimum").asInt()).isEqualTo(1);
        assertThat(size.get("maximum").asInt()).isEqualTo(100);
        assertThat(size.get("default").asInt()).isEqualTo(20);

        JsonNode reservationId = parameterSchema("/admin/refunds", "get", "reservationId");
        assertThat(reservationId.get("type").asString()).isEqualTo("integer");
        assertThat(reservationId.get("format").asString()).isEqualTo("int64");
        assertThat(reservationId.get("minimum").asInt()).isEqualTo(1);

        JsonNode typeFilter = parameterSchema("/admin/payment-incidents/late-payments", "get", "reservationType");
        assertThat(textValues(typeFilter.get("enum"))).containsExactly("ORDER", "GUEST_ORDER");
        assertThat(textValues(property("LatePaymentIncident", "reservationType").get("enum")))
                .containsExactly("ORDER", "GUEST_ORDER");
    }

    @Test
    void documentsRequestConstraints() {
        assertThat(textValues(property("UserCreationDTO", "role").get("enum")))
                .containsExactlyElementsOf(Arrays.stream(Role.values()).map(Role::name).toList());
        assertThat(property("Request", "expectedVersion").get("minimum").asInt(-1)).isZero();
        assertThat(property("AdminAppointmentCreationRequest", "offerId").get("minimum").asInt()).isEqualTo(1);
        assertThat(property("Customer", "userId").get("minimum").asInt()).isEqualTo(1);
        JsonNode supportCase = property("AbsenceEvidence", "stripeSupportCase");
        assertThat(supportCase.get("minLength").asInt()).isEqualTo(1);
        assertThat(supportCase.get("maxLength").asInt()).isEqualTo(160);
        assertThat("   ").doesNotContainPattern(supportCase.get("pattern").asString());
        assertThat(textValues(schemas().at("/AdminAppointmentCreationRequest/required")))
                .containsExactlyInAnyOrder("offerId", "start", "sendConfirmation", "customer");
    }

    @Test
    void reservesDateTimeFormatForValuesWithAnOffset() {
        Set<String> dateTimeProperties = new TreeSet<>();
        int localProperties = 0;
        for (String schema : schemas().propertyNames()) {
            JsonNode properties = schemas().get(schema).path("properties");
            for (String name : properties.propertyNames()) {
                JsonNode field = properties.get(name);
                JsonNode value = field.has("items") ? field.get("items") : field;
                if ("date-time".equals(value.path("format").asString(""))) {
                    dateTimeProperties.add(schema + "." + name);
                }
                if (SALON_LOCAL_DATE_TIME_PATTERN.equals(value.path("pattern").asString(""))) {
                    localProperties++;
                    assertThat(value.has("format")).as("%s.%s", schema, name).isFalse();
                    assertThat(textValues(value.get("type"))).as("%s.%s", schema, name).contains("string");
                    assertThat(value.path("description").asString("")).as("%s.%s", schema, name)
                            .contains("Europe/Warsaw");
                    assertThat(value.has("example")).as("%s.%s", schema, name).isTrue();
                }
            }
        }

        assertThat(dateTimeProperties).containsExactlyInAnyOrderElementsOf(RFC_3339_PROPERTIES);
        assertThat(localProperties).isEqualTo(27);
        assertThat("2027-08-17T14:30").matches(SALON_LOCAL_DATE_TIME_PATTERN);
        assertThat("2027-08-17T14:30:00Z").doesNotMatch(SALON_LOCAL_DATE_TIME_PATTERN);
        assertThat("2027-08-17T14:30:00+02:00").doesNotMatch(SALON_LOCAL_DATE_TIME_PATTERN);
    }

    @Test
    void examplesMatchTheirSchemas() {
        assertExamples(document, "#", new OpenApiSchemaValidator(document));
    }

    @Test
    void successfulResponsesRequireEveryFieldThatIsAlwaysReturned() {
        Set<String> responseSchemas = new TreeSet<>();
        for (JsonNode pathItem : document.get("paths")) {
            for (JsonNode operation : pathItem) {
                JsonNode responses = operation.path("responses");
                for (String status : responses.propertyNames()) {
                    if (status.startsWith("2")) {
                        collectReferencedSchemas(responses.get(status), responseSchemas);
                    }
                }
            }
        }

        assertThat(responseSchemas).contains("OrderDTO", "AdminCancellationRefundDetails", "Visit")
                .doesNotContain("SseEmitter");
        for (String schema : responseSchemas) {
            Set<String> alwaysReturned = new HashSet<>(schemas().get(schema).get("properties").propertyNames());
            alwaysReturned.removeAll(OPTIONAL_RESPONSE_PROPERTIES.getOrDefault(schema, Set.of()));
            assertThat(textValues(schemas().get(schema).path("required"))).as(schema)
                    .containsExactlyInAnyOrderElementsOf(alwaysReturned);
        }
    }

    private void collectReferencedSchemas(JsonNode node, Set<String> names) {
        for (JsonNode reference : node.findValues("$ref")) {
            // Shared response headers are also referenced, but are not schemas.
            if (!reference.asString().startsWith("#/components/schemas/")) {
                continue;
            }
            String name = reference.asString().substring("#/components/schemas/".length());
            if (names.add(name)) {
                collectReferencedSchemas(schemas().get(name), names);
            }
        }
    }

    private void assertExamples(JsonNode node, String location, OpenApiSchemaValidator validator) {
        if (node.isObject() && node.has("example")) {
            JsonNode schema = node.has("schema") ? node.get("schema") : node;
            assertThat(validator.validate(node.get("example"), schema, location)).isEmpty();
        }
        if (node.isObject()) {
            for (String name : node.propertyNames()) {
                assertExamples(node.get(name), location + "/" + name, validator);
            }
        } else if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                assertExamples(node.get(index), location + "/" + index, validator);
            }
        }
    }

    private JsonNode schemas() {
        return document.at("/components/schemas");
    }

    private JsonNode property(String schema, String name) {
        return schemas().path(schema).path("properties").path(name);
    }

    private JsonNode parameterSchema(String path, String method, String name) {
        return document.get("paths").get(path).get(method).get("parameters").valueStream()
                .filter(parameter -> name.equals(parameter.get("name").asString()))
                .findFirst().orElseThrow().get("schema");
    }

    /** Returns array values, a single scalar value, or an empty list for an absent node. */
    private static List<String> textValues(JsonNode node) {
        if (node.isMissingNode()) {
            return List.of();
        }
        return node.isArray() ? node.valueStream().map(value -> value.asString("null")).toList()
                : List.of(node.asString());
    }

    private void assertEnumExamples(JsonNode node, String location) {
        if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                assertEnumExamples(node.get(index), location + "/" + index);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }

        if (node.has("enum")) {
            if (node.has("example")) {
                assertEnumExample(node, node.get("example"), location);
            }
            for (JsonNode example : node.path("examples")) {
                assertEnumExample(node, example, location);
            }
        }

        for (String property : node.propertyNames()) {
            assertEnumExamples(node.get(property), location + "/" + property);
        }
    }

    private void assertEnumExample(JsonNode schema, JsonNode example, String location) {
        assertThat(schema.get("enum").values()).as(location).contains(example);
        if (example.isString()) {
            JsonNode type = schema.path("type");
            if (type.isArray()) {
                assertThat(type.values()).as(location).anyMatch(item -> "string".equals(item.asString()));
            } else {
                assertThat(type.asString()).as(location).isEqualTo("string");
            }
        }
    }
}
