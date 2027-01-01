package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarStreamService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundService;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.security.AuthenticatedUser;
import pl.barbershopproject.barbershop.security.CurrentUserProvider;
import pl.barbershopproject.barbershop.user.Role;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/** Uses spies to reproduce errors that otherwise depend on the timing of concurrent requests. */
class OpenApiConcurrentErrorContractHttpIntegrationTest extends BaseIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private StripeRefundService refundService;

    @MockitoSpyBean
    private CurrentUserProvider currentUserProvider;

    @MockitoSpyBean
    private AppointmentCalendarStreamService streamService;

    private HttpApiClient client;
    private ErrorResponseContract contract;

    @BeforeEach
    void loadDocument() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        contract = new ErrorResponseContract(client, objectMapper);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    /** The refund stays REQUESTED because its outcome could not be stored. */
    @Test
    void cancellationWithAnUnrecordedRefundOutcomeIsABadGateway() throws Exception {
        doThrow(new RefundReconciliationRequiredException(new IllegalStateException("concurrent change")))
                .when(refundService).submitReservedRefund(anyLong());
        String visit = "\"idOffer\":%d,\"visitDate\":\"2026-02-05T%s:00:00\",\"paymentMethod\":\"GOTOWKA\"";
        long offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        book("/orders", "{" + visit.formatted(offerId, "10") + "}");
        book("/guestorders", """
                {"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700","email":"guest@example.com",%s}
                """.formatted(visit.formatted(offerId, "12")));
        jdbc.update("""
                UPDATE payment SET payment_method = 'KARTA_ONLINE', payment_status = 'OPLACONA',
                                   stripe_payment_intent_id = CONCAT('pi_', id_payment)
                """);

        contract.assertError(502, "POST /admin/orders/{orderId}/cancel", "/admin/orders/"
                        + queryForNumber("SELECT MAX(id_order) FROM user_order") + "/cancel?expectedVersion=0",
                ADMIN, null, Map.of());
        contract.assertError(502, "POST /admin/guest-orders/{guestOrderId}/cancel", "/admin/guest-orders/"
                        + queryForNumber("SELECT MAX(id_guest_order) FROM guest_order") + "/cancel?expectedVersion=0",
                ADMIN, null, Map.of());

        assertThat(queryForNumber("SELECT COUNT(*) FROM payment_refund WHERE refund_status = 'REQUESTED'")).isEqualTo(2);
    }

    /** The account disappears after the bearer token has been accepted. */
    @Test
    void currentUserDeletedDuringTheRequestIsUnauthorized() throws Exception {
        doReturn(new AuthenticatedUser(999999L, Role.USER)).when(currentUserProvider).getCurrentUser();

        HttpResponse<String> response = contract.assertError(401, "GET /users/me", "/users/me", USER, null, Map.of());

        assertThat(response.body()).isEmpty();
    }

    /** All stream slots of the administrator are taken. */
    @Test
    void exhaustedStreamLimitIsReportedWithoutABody() throws Exception {
        doReturn(null).when(streamService).open(anyLong(), any());

        contract.assertError(429, "GET /admin/appointments/calendar/stream", "/admin/appointments/calendar/stream",
                ADMIN, null, Map.of());
    }

    private void book(String path, String body) throws Exception {
        HttpResponse<String> response = client.send("POST", path, USER, body, Map.of("Idempotency-Key", "booking"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
