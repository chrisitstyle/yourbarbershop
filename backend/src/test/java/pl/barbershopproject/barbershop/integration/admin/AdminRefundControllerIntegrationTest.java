
package pl.barbershopproject.barbershop.integration.admin;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistoryItemDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistoryResponseDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistorySummaryDTO;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefund;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Verifies administrator-only refund lookup using persisted refund records
 */
class AdminRefundControllerIntegrationTest extends BaseIntegrationTest {

    private static final Instant REQUESTED_AT = Instant.parse("2026-11-04T12:30:00Z");

    private static final Instant COMPLETED_AT = Instant.parse("2026-11-04T12:31:00Z");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private PaymentRefundRepository paymentRefundRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private GuestOrderRepository guestOrderRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JwtService jwtService;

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
    void shouldReturnSuccessfulRefundDetails() throws Exception {
        PaymentRefund refund = createRegisteredRefund(RefundStatus.SUCCEEDED);

        Long refundId = refund.getIdPaymentRefund();
        Long paymentId = refund.getPayment().getIdPayment();

        mockMvc.perform(get("/admin/refunds/{refundId}", refundId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundId").value(refundId))
                .andExpect(jsonPath("$.paymentId").value(paymentId))
                .andExpect(jsonPath("$.stripeRefundId")
                        .value("re_admin_lookup_test"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.amount").value(80.00))
                .andExpect(jsonPath("$.currency").value("PLN"))
                .andExpect(jsonPath("$.requestedAt")
                        .value("2026-11-04T12:30:00Z"))
                .andExpect(jsonPath("$.completedAt")
                        .value("2026-11-04T12:31:00Z"));

        PaymentRefund storedRefund = paymentRefundRepository
                .findById(refundId)
                .orElseThrow();

        assertEquals(RefundStatus.SUCCEEDED, storedRefund.getRefundStatus());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnPendingRefundWithoutCompletionDate() throws Exception {

        PaymentRefund refund = createRegisteredRefund(RefundStatus.PENDING);

        mockMvc.perform(get(
                        "/admin/refunds/{refundId}",
                        refund.getIdPaymentRefund()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.stripeRefundId").doesNotExist())
                .andExpect(jsonPath("$.completedAt").doesNotExist());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnRefundRequiringReconciliation() throws Exception {

        PaymentRefund refund = createRegisteredRefund(RefundStatus.RECONCILIATION_REQUIRED);

        mockMvc.perform(get(
                        "/admin/refunds/{refundId}",
                        refund.getIdPaymentRefund()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status")
                        .value("RECONCILIATION_REQUIRED"))
                .andExpect(jsonPath("$.failureReason")
                        .value("Stripe refund outcome requires reconciliation"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnRefundBelongingToGuestOrder() throws Exception {
        PaymentRefund refund = createGuestRefund();

        mockMvc.perform(get("/admin/refunds/{refundId}",
                        refund.getIdPaymentRefund()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundId")
                        .value(refund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.paymentId")
                        .value(refund.getPayment().getIdPayment()))
                .andExpect(jsonPath("$.status").value("REQUESTED"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnNotFoundWhenRefundDoesNotExist() throws Exception {
        mockMvc.perform(get("/admin/refunds/{refundId}", 999999L))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail")
                        .value("Zwrot o ID: 999999 nie istnieje"));
    }

    @Test
    @WithMockUser(authorities = "USER")
    void shouldRejectRefundLookupByRegularUser() throws Exception {
        mockMvc.perform(get("/admin/refunds/{refundId}", 999999L))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldRejectRefundLookupByUnauthenticatedUser() throws Exception {

        mockMvc.perform(get("/admin/refunds/{refundId}", 999999L))
                .andExpect(status().isUnauthorized());
    }


    /** Equal timestamps must still give stable, complete pages across both reservation types. */
    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldReturnPaginatedRefundHistoryWithSummary() throws Exception {
        PaymentRefund successfulRefund = createRegisteredRefund(RefundStatus.SUCCEEDED);
        PaymentRefund guestRefund = createGuestRefund();

        PaymentRefund failedRefund = createRegisteredRefund(RefundStatus.FAILED);

        mockMvc.perform(get("/admin/refunds")
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.summary.completed").value(1))
                .andExpect(jsonPath("$.summary.inProgress").value(1))
                .andExpect(jsonPath("$.summary.requiresAttention").value(1))
                .andExpect(jsonPath("$.content[0].refundId")
                        .value(failedRefund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.content[0].reservationType")
                        .value("REGISTERED"))
                .andExpect(jsonPath("$.content[0].status")
                        .value("FAILED"))
                .andExpect(jsonPath("$.content[1].refundId").value(guestRefund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.content[1].reservationType").value("GUEST"));

        mockMvc.perform(get("/admin/refunds").param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].refundId").value(successfulRefund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.content[0].reservationType").value("REGISTERED"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldFilterRefundHistoryByStatus() throws Exception {
        PaymentRefund successfulRefund = createRegisteredRefund(RefundStatus.SUCCEEDED);

        createGuestRefund();

        mockMvc.perform(get("/admin/refunds")
                        .param("status", "SUCCEEDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].refundId")
                        .value(successfulRefund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.content[0].status")
                        .value("SUCCEEDED"))
                .andExpect(jsonPath("$.summary.completed").value(1))
                .andExpect(jsonPath("$.summary.inProgress").value(1));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldFilterRefundHistoryByGuestReservationId() throws Exception {

        PaymentRefund guestRefund = createGuestRefund();

        Long guestOrderId = guestRefund.getPayment()
                .getGuestOrder()
                .getIdGuestOrder();

        mockMvc.perform(get("/admin/refunds")
                        .param("reservationId", guestOrderId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].refundId")
                        .value(guestRefund.getIdPaymentRefund()))
                .andExpect(jsonPath("$.content[0].reservationId")
                        .value(guestOrderId))
                .andExpect(jsonPath("$.content[0].reservationType")
                        .value("GUEST"));
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void shouldRejectInvalidRefundHistoryPagination() throws Exception {
        mockMvc.perform(get("/admin/refunds")
                        .param("page", "-1"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/admin/refunds")
                        .param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/admin/refunds").param("size", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/admin/refunds").param("reservationId", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/admin/refunds").param("status", "UNKNOWN")).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(authorities = "USER")
    void shouldRejectRefundHistoryLookupByRegularUser() throws Exception {

        mockMvc.perform(get("/admin/refunds")).andExpect(status().isForbidden());
    }

    @Test
    void shouldRejectUnauthenticatedRefundHistoryLookup() throws Exception {

        mockMvc.perform(get("/admin/refunds")).andExpect(status().isUnauthorized());
    }


    /**
     * Measures synchronous JWT requests after fixture commit. Equal request times force
     * the refund ID tie-breaker to determine page boundaries for both reservation types.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 5, 20, 23, 100})
    void shouldReadRefundPagesWithoutPerRowQueries(int total) {
        List<AdminRefundHistoryItemDTO> refunds = new ArrayList<>();
        transactions.executeWithoutResult(transaction -> {
            for (int index = 0; index < total; index++) {
                PaymentRefund refund = index % 2 == 0
                        ? createRegisteredRefund(RefundStatus.PENDING)
                        : createGuestRefund(RefundStatus.PENDING);
                refunds.add(AdminRefundHistoryItemDTO.from(refund));
            }
            entityManager.flush();
            entityManager.clear();
        });

        Collections.reverse(refunds);
        var summary = new AdminRefundHistorySummaryDTO(0, total, 0);
        int size = Math.max(1, total);
        List<Executable> reads = new ArrayList<>();
        reads.add(() -> assertHistory(refunds, summary, null, null, 0, size));
        reads.add(() -> assertHistory(refunds, summary, RefundStatus.PENDING, null, 0, size));
        reads.add(() -> assertHistory(refunds, summary, RefundStatus.FAILED, null, 0, 20));
        if (size != 20) {
            reads.add(() -> assertHistory(refunds, summary, null, null, 0, 20));
        }
        if (total == 23) {
            reads.add(() -> assertHistory(refunds, summary, null, null, 1, 20));
            reads.add(() -> assertHistory(refunds, summary, null, null, 2, 20));
        }
        if (total == 100) {
            reads.add(() -> assertHistory(refunds, summary, null, null, 0, 1));
            reads.add(() -> assertHistory(refunds, summary, null, null, 0, 5));
            reads.add(() -> assertHistory(refunds, summary, null, null, 2, 20));
        }
        assertAll(reads);
    }

    /** Exercises both ID sequences, shared payments and status-independent dashboard totals. */
    @Test
    void shouldFilterRefundsAcrossOverlappingReservationIds() {
        List<AdminRefundHistoryItemDTO> refunds = new ArrayList<>();
        transactions.executeWithoutResult(transaction -> {
            PaymentRefund registered = createRegisteredRefund(RefundStatus.REQUESTED);
            PaymentRefund guest = createGuestRefund(RefundStatus.SUBMITTING);
            assertThat(registered.getPayment().getOrder().getIdOrder())
                    .isEqualTo(guest.getPayment().getGuestOrder().getIdGuestOrder());
            registered.setRequestedAt(REQUESTED_AT.plusSeconds(5));
            refunds.add(AdminRefundHistoryItemDTO.from(guest));
            for (RefundStatus status : List.of(RefundStatus.SUCCEEDED, RefundStatus.FAILED,
                    RefundStatus.CANCELED, RefundStatus.REQUIRES_ACTION, RefundStatus.RECONCILIATION_REQUIRED)) {
                refunds.addFirst(AdminRefundHistoryItemDTO.from(createRegisteredRefund(status)));
            }
            refunds.addFirst(AdminRefundHistoryItemDTO.from(persistRefund(registered.getPayment(), RefundStatus.PENDING)));
            refunds.addFirst(AdminRefundHistoryItemDTO.from(registered));
            entityManager.flush();
            entityManager.clear();
        });

        var summary = new AdminRefundHistorySummaryDTO(1, 3, 4);
        Long reservationId = refunds.getFirst().reservationId();
        List<Executable> reads = new ArrayList<>(List.of(
                () -> assertHistory(refunds, summary, null, null, 0, 20),
                () -> assertHistory(refunds, summary, null, reservationId, 0, 2),
                () -> assertHistory(refunds, summary, null, reservationId, 1, 2),
                () -> assertHistory(refunds, summary, RefundStatus.SUBMITTING, reservationId, 0, 1),
                () -> assertHistory(refunds, summary, RefundStatus.FAILED, reservationId, 0, 1),
                () -> assertHistory(refunds, summary, null, 999999L, 0, 5)
        ));
        for (RefundStatus status : RefundStatus.values()) {
            reads.add(() -> assertHistory(refunds, summary, status, null, 0, 1));
        }
        assertAll(reads);
    }

    private void assertHistory(List<AdminRefundHistoryItemDTO> refunds, AdminRefundHistorySummaryDTO summary,
                               RefundStatus refundStatus, Long reservationId, int page, int size) throws Exception {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        List<AdminRefundHistoryItemDTO> matching = refunds.stream()
                .filter(row -> refundStatus == null || row.status() == refundStatus)
                .filter(row -> reservationId == null || row.reservationId().equals(reservationId))
                .toList();
        var content = matching.stream().skip((long) page * size).limit(size).toList();
        var expected = new AdminRefundHistoryResponseDTO(content, page, size, matching.size(),
                Math.ceilDiv(matching.size(), size), summary);
        String path = "/admin/refunds?page=" + page + "&size=" + size
                + (refundStatus == null ? "" : "&status=" + refundStatus)
                + (reservationId == null ? "" : "&reservationId=" + reservationId);
        String bearer = "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(
                userRepository.findByEmail("admin@test.com").orElseThrow()));
        var read = SqlStatementRecorder.measure(() -> mockMvc.perform(get(path).header("Authorization", bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(mapper.readTree(read.result())).isEqualTo(mapper.readTree(mapper.writeValueAsString(expected)));

        // Spring Data can infer totals from a partial page, except for empty pages beyond the first.
        boolean needsCount = content.size() == size || (page > 0 && content.isEmpty());
        assertThat(read.statements()).as(path).hasSize(needsCount ? 6 : 5);
        assertThat(read.statements().getFirst()).containsIgnoringCase("from `user`");
        assertThat(read.statements().get(1)).containsIgnoringCase("from payment_refund");
        assertThat(read.statements().subList(2, read.statements().size()))
                .allSatisfy(sql -> assertThat(sql).containsIgnoringCase("count("));
    }

    private PaymentRefund createRegisteredRefund(RefundStatus status) {
        Offer offer = getRequiredOffer();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        Order order = Order.builder()
                .user(userRepository
                        .findByEmail("johndoe@example.com")
                        .orElseThrow())
                .offer(offer)
                .bookedOffer(BookedOffer.from(offer))
                .orderDate(now)
                .visitDate(now.plusDays(30))
                .orderStatus(OrderStatus.ANULOWANE)
                .build();

        Payment payment = createPayment(status);

        payment.setOrder(order);
        order.setPayment(payment);

        Order savedOrder = orderRepository.saveAndFlush(order);

        return persistRefund(savedOrder.getPayment(), status);
    }

    private PaymentRefund createGuestRefund() {
        return createGuestRefund(RefundStatus.REQUESTED);
    }

    private PaymentRefund createGuestRefund(RefundStatus status) {
        Offer offer = getRequiredOffer();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        GuestOrder guestOrder = GuestOrder.builder()
                .firstname("Refund")
                .lastname("Guest")
                .phonenumber("500600700")
                .email("refund-lookup@example.test")
                .offer(offer)
                .bookedOffer(BookedOffer.from(offer))
                .orderDate(now)
                .visitDate(now.plusDays(30))
                .orderStatus(OrderStatus.ANULOWANE)
                .build();

        Payment payment = createPayment(status);
        payment.setPaymentMethod(PaymentMethod.BLIK_ONLINE);

        payment.setGuestOrder(guestOrder);
        guestOrder.setPayment(payment);

        GuestOrder savedGuestOrder = guestOrderRepository.saveAndFlush(guestOrder);

        return persistRefund(savedGuestOrder.getPayment(), status);
    }

    private Payment createPayment(RefundStatus refundStatus) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        return Payment.builder()
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(
                        refundStatus == RefundStatus.SUCCEEDED
                                ? PaymentStatus.ZWROCONA
                                : PaymentStatus.OPLACONA)
                .stripePaymentIntentId("pi_admin_refund_lookup")
                .amount(new BigDecimal("80.00"))
                .currency("PLN")
                .createdAt(now)
                .paidAt(now)
                .build();
    }

    private PaymentRefund persistRefund(
            Payment payment,
            RefundStatus refundStatus
    ) {
        boolean succeeded = refundStatus == RefundStatus.SUCCEEDED;

        PaymentRefund refund = PaymentRefund.builder()
                .payment(payment)
                .idempotencyKey(UUID.randomUUID().toString())
                .stripeRefundId(succeeded ? "re_admin_lookup_test" : null)
                .amount(new BigDecimal("80.00"))
                .currency("PLN")
                .refundStatus(refundStatus)
                .requestedAt(REQUESTED_AT)
                .completedAt(succeeded ? COMPLETED_AT : null)
                .failureReason(
                        refundStatus == RefundStatus.RECONCILIATION_REQUIRED
                                ? "Stripe refund outcome requires reconciliation"
                                : null)
                .build();

        return paymentRefundRepository.saveAndFlush(refund);
    }

    private Offer getRequiredOffer() {
        return offerRepository.findAll()
                .stream()
                .findFirst()
                .orElseThrow();
    }
}
