package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
