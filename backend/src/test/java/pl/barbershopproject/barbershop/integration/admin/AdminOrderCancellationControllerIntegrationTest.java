package pl.barbershopproject.barbershop.integration.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.order.AdminCancellationResult;
import pl.barbershopproject.barbershop.order.OrderCancellationService;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.RefundResult;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.stream.Stream;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;


class AdminOrderCancellationControllerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private OrderCancellationService orderCancellationService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldCancelUnpaidOrderAsAdmin() throws Exception {
        AdminCancellationResult cancellationResult = new AdminCancellationResult(
                7L,
                AdminCancellationResult.ReservationType.REGISTERED,
                OrderStatus.ANULOWANE,
                null);

        when(orderCancellationService.cancelRegisteredOrder(7L, 0L))
                .thenReturn(cancellationResult);

        mockMvc.perform(post("/admin/orders/7/cancel").param("expectedVersion", "0"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.reservationId").value(7))
                .andExpect(jsonPath("$.reservationType").value("REGISTERED"))
                .andExpect(jsonPath("$.orderStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.refund").doesNotExist());

        verify(orderCancellationService).cancelRegisteredOrder(7L, 0L);
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnAcceptedWhenRefundIsPending() throws Exception {
        AdminCancellationResult cancellationResult = new AdminCancellationResult(
                8L,
                AdminCancellationResult.ReservationType.REGISTERED,
                OrderStatus.ANULOWANE,
                new RefundResult(
                        15L,
                        "re_test_pending",
                        RefundStatus.PENDING));

        when(orderCancellationService.cancelRegisteredOrder(8L, 0L))
                .thenReturn(cancellationResult);

        mockMvc.perform(post("/admin/orders/8/cancel").param("expectedVersion", "0"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.refund.refundId").value(15))
                .andExpect(jsonPath("$.refund.status").value("PENDING"))
                .andExpect(jsonPath("$.refund.stripeRefundId")
                        .value("re_test_pending"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldCancelGuestOrderAsAdmin() throws Exception {
        AdminCancellationResult cancellationResult = new AdminCancellationResult(
                9L,
                AdminCancellationResult.ReservationType.GUEST,
                OrderStatus.ANULOWANE,
                null);

        when(orderCancellationService.cancelGuestOrder(9L, 0L))
                .thenReturn(cancellationResult);

        mockMvc.perform(post("/admin/guest-orders/9/cancel").param("expectedVersion", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationType").value("GUEST"))
                .andExpect(jsonPath("$.orderStatus").value("ANULOWANE"));

        verify(orderCancellationService).cancelGuestOrder(9L, 0L);
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnAcceptedWhenRefundRequiresReconciliation() throws Exception {

        AdminCancellationResult cancellationResult = new AdminCancellationResult(
                10L,
                AdminCancellationResult.ReservationType.REGISTERED,
                OrderStatus.ANULOWANE,
                new RefundResult(
                        20L,
                        null,
                        RefundStatus.RECONCILIATION_REQUIRED));

        when(orderCancellationService.cancelRegisteredOrder(10L, 0L))
                .thenReturn(cancellationResult);

        mockMvc.perform(post("/admin/orders/10/cancel").param("expectedVersion", "0"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderStatus").value("ANULOWANE"))
                .andExpect(jsonPath("$.refund.status")
                        .value("RECONCILIATION_REQUIRED"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnProblemDetailWhenGuestOrderDoesNotExist() throws Exception {
        when(orderCancellationService.cancelGuestOrder(999L, 0L)).thenThrow(new GuestOrderNotFoundException(999L));

        mockMvc.perform(post("/admin/guest-orders/999/cancel").param("expectedVersion", "0"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").value("Nie znaleziono zamówienia gościa o ID: 999"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnNotFoundWhenOrderDoesNotExist() throws Exception {
        when(orderCancellationService.cancelRegisteredOrder(999L, 0L))
                .thenThrow(new OrderNotFoundException(999L));

        mockMvc.perform(post("/admin/orders/999/cancel").param("expectedVersion", "0"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Zamówienie o ID: 999 nie istnieje"));

        verify(orderCancellationService).cancelRegisteredOrder(999L, 0L);
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldRejectAlreadyCancelledOrder() throws Exception {
        when(orderCancellationService.cancelRegisteredOrder(11L, 0L))
                .thenThrow(new OrderStatusChangeNotAllowedException("Można anulować tylko aktywną rezerwację"));

        mockMvc.perform(post("/admin/orders/11/cancel").param("expectedVersion", "0"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Można anulować tylko aktywną rezerwację"));
    }

    @ParameterizedTest
    @MethodSource("refundErrors")
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnRefundErrorAsJson(RuntimeException exception, HttpStatus expectedStatus) throws Exception {
        when(orderCancellationService.cancelRegisteredOrder(7L, 0L)).thenThrow(exception);

        mockMvc.perform(post("/admin/orders/7/cancel").param("expectedVersion", "0"))
                .andExpect(status().is(expectedStatus.value()))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.message").value(exception.getMessage()))
                .andExpect(jsonPath("$.status").value(expectedStatus.name()))
                .andExpect(jsonPath("$.timestamp").value("2026-01-16T13:00:00"));
    }

    private static Stream<Arguments> refundErrors() {
        return Stream.of(
                Arguments.of(new PaymentNotFoundException(), HttpStatus.NOT_FOUND),
                Arguments.of(new RefundNotFoundException(), HttpStatus.NOT_FOUND),
                Arguments.of(new RefundAlreadyExistsException(), HttpStatus.CONFLICT),
                Arguments.of(new RefundAlreadySubmittedException(), HttpStatus.CONFLICT),
                Arguments.of(new RefundReconciliationRequiredException(new IllegalStateException("Stripe unavailable")),
                        HttpStatus.BAD_GATEWAY),
                Arguments.of(new RefundNotAllowedException("Stripe PaymentIntent is missing"), HttpStatus.CONFLICT));
    }

    @Test
    @WithMockUser(authorities = "USER")
    void shouldRejectCancellationByRegularUser() throws Exception {
        mockMvc.perform(post("/admin/orders/7/cancel").param("expectedVersion", "0"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(orderCancellationService);
    }

    @Test
    void shouldRejectCancellationByUnauthenticatedUser() throws Exception {
        mockMvc.perform(post("/admin/orders/7/cancel").param("expectedVersion", "0"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(orderCancellationService);
    }
}
