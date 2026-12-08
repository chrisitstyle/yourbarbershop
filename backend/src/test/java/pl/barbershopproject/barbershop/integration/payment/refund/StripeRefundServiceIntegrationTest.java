package pl.barbershopproject.barbershop.integration.payment.refund;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpServerErrorException;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.*;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

class StripeRefundServiceIntegrationTest extends BaseIntegrationTest {

    private static final String PAYMENT_INTENT_ID = "pi_refund_test";
    private static final BigDecimal PAYMENT_AMOUNT = new BigDecimal("80.00");

    private static final WireMockServer stripeTestServer = new WireMockServer(
            com.github.tomakehurst.wiremock.core.WireMockConfiguration
                    .options()
                    .dynamicPort());

    static {
        stripeTestServer.start();
    }

    @DynamicPropertySource
    static void configureStripeProperties(DynamicPropertyRegistry registry) {
        registry.add("stripe.api-base-url", stripeTestServer::baseUrl);
        registry.add("stripe.secret-key", () -> "sk_test_wiremock");
    }

    @Autowired
    private StripeRefundService stripeRefundService;

    @Autowired
    private PaymentRefundRepository paymentRefundRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void resetStripeStubs() {
        stripeTestServer.resetAll();
    }

    @AfterAll
    static void stopStripeServer() {
        stripeTestServer.stop();
    }

    @Test
    void shouldRefundFullPaymentAndPreventDuplicateRefund() {
        Payment payment = createPaidOnlinePayment();

        stubSuccessfulPaymentIntent();
        stubRefundResponse("succeeded");

        RefundResult refundResult = stripeRefundService.requestFullRefund(payment.getIdPayment());

        assertEquals(RefundStatus.SUCCEEDED, refundResult.refundStatus());
        assertEquals("re_test_123", refundResult.stripeRefundId());

        Payment updatedPayment = paymentRepository
                .findById(payment.getIdPayment())
                .orElseThrow();

        assertEquals(PaymentStatus.ZWROCONA,
                updatedPayment.getPaymentStatus());

        PaymentRefund savedRefund = getRefund(payment.getIdPayment());

        assertEquals(PAYMENT_AMOUNT, savedRefund.getAmount());
        assertNotNull(savedRefund.getCompletedAt());

        verifyRefundRequestCount(1);


        long paymentId = payment.getIdPayment();

        RefundNotAllowedException exception = assertThrows(
                RefundNotAllowedException.class,
                () -> stripeRefundService.requestFullRefund(paymentId));

        assertEquals("Only completed online payments can be refunded", exception.getMessage());
        assertEquals(savedRefund.getIdPaymentRefund(), getRefund(paymentId).getIdPaymentRefund());

        verifyRefundRequestCount(1);
    }

    @Test
    void shouldLeavePaidPaymentWithoutRefundWhenCurrencyIsUnsupported() {
        Payment payment = createPaidOnlinePayment();
        payment.setCurrency("EUR");
        long paymentId = paymentRepository.saveAndFlush(payment).getIdPayment();

        RefundNotAllowedException exception = assertThrows(RefundNotAllowedException.class,
                () -> stripeRefundService.requestFullRefund(paymentId));

        assertEquals("Invalid payment amount or currency", exception.getMessage());
        assertFalse(paymentRefundRepository.existsByPayment_IdPayment(paymentId));
        assertEquals(PaymentStatus.OPLACONA, paymentRepository.findById(paymentId).orElseThrow().getPaymentStatus());
        stripeTestServer.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void shouldLeaveReservedRefundUnsubmittedWhenStoredCurrencyIsUnsupported() {
        Payment payment = createPaidOnlinePayment();
        PaymentRefund refund = PaymentRefund.builder()
                .payment(payment)
                .refundStatus(RefundStatus.REQUESTED)
                .idempotencyKey("unsupported-currency-refund")
                .amount(payment.getAmount())
                .currency("EUR")
                .requestedAt(clock.instant())
                .build();
        long refundId = paymentRefundRepository.saveAndFlush(refund).getIdPaymentRefund();

        RefundNotAllowedException exception = assertThrows(RefundNotAllowedException.class,
                () -> stripeRefundService.submitReservedRefund(refundId));

        assertEquals("Invalid payment amount or currency", exception.getMessage());
        assertEquals(RefundStatus.REQUESTED, getRefund(payment.getIdPayment()).getRefundStatus());
        stripeTestServer.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void shouldKeepRefundPendingAndRejectResubmission() {
        Payment payment = createPaidOnlinePayment();

        stubSuccessfulPaymentIntent();
        stubRefundResponse("pending");

        RefundResult refundResult = stripeRefundService.requestFullRefund(payment.getIdPayment());

        assertEquals(RefundStatus.PENDING, refundResult.refundStatus());

        Payment updatedPayment = paymentRepository
                .findById(payment.getIdPayment())
                .orElseThrow();

        assertEquals(PaymentStatus.OPLACONA, updatedPayment.getPaymentStatus());

        assertNull(getRefund(payment.getIdPayment()).getCompletedAt());

        Long refundId = refundResult.refundId();
        RefundAlreadySubmittedException exception = assertThrows(RefundAlreadySubmittedException.class,
                () -> stripeRefundService.submitReservedRefund(refundId));

        assertEquals("Refund has already been submitted", exception.getMessage());
        assertEquals(RefundStatus.PENDING, getRefund(payment.getIdPayment()).getRefundStatus());
        stripeTestServer.verify(1, getRequestedFor(urlEqualTo("/v1/payment_intents/" + PAYMENT_INTENT_ID)));
        verifyRefundRequestCount(1);
    }

    @Test
    void shouldRequireReconciliationWhenStripeReturnsServerError() {
        Payment payment = createPaidOnlinePayment();

        stubSuccessfulPaymentIntent();

        stripeTestServer.stubFor(
                post(urlEqualTo("/v1/refunds"))
                        .willReturn(
                                aResponse()
                                        .withStatus(500)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{}")));

        long paymentId = payment.getIdPayment();

        RefundReconciliationRequiredException exception = assertThrows(
                RefundReconciliationRequiredException.class,
                () -> stripeRefundService.requestFullRefund(
                        paymentId));

        assertEquals("Refund outcome requires verification with Stripe", exception.getMessage());
        assertInstanceOf(HttpServerErrorException.class, exception.getCause());

        PaymentRefund savedRefund = getRefund(payment.getIdPayment());

        assertEquals(RefundStatus.RECONCILIATION_REQUIRED,
                savedRefund.getRefundStatus());

        assertNotNull(savedRefund.getIdempotencyKey());

        RefundAlreadyExistsException repeatedRequest = assertThrows(
                RefundAlreadyExistsException.class,
                () -> stripeRefundService.requestFullRefund(
                        paymentId));

        assertEquals("A refund request already exists for this payment", repeatedRequest.getMessage());
        assertEquals(savedRefund.getIdPaymentRefund(), getRefund(paymentId).getIdPaymentRefund());

        verifyRefundRequestCount(1);
    }

    @Test
    void shouldRejectRefundWhenStripePaymentAmountDoesNotMatch() {
        Payment payment = createPaidOnlinePayment();

        stripeTestServer.stubFor(
                get(urlEqualTo("/v1/payment_intents/" + PAYMENT_INTENT_ID))
                        .willReturn(okJson("""
                                {
                                  "id": "pi_refund_test",
                                  "status": "succeeded",
                                  "amount_received": 7000,
                                  "currency": "pln"
                                }
                                """)));

        long paymentId = payment.getIdPayment();

        RefundReconciliationRequiredException exception = assertThrows(
                RefundReconciliationRequiredException.class,
                () -> stripeRefundService.requestFullRefund(paymentId));

        assertEquals("Refund outcome requires verification with Stripe", exception.getMessage());
        assertInstanceOf(IllegalStateException.class, exception.getCause());
        assertEquals("Stripe PaymentIntent does not match the stored payment", exception.getCause().getMessage());

        assertEquals(RefundStatus.RECONCILIATION_REQUIRED,
                getRefund(payment.getIdPayment()).getRefundStatus());

        verifyRefundRequestCount(0);
    }

    @Test
    void shouldRequireReconciliationWhenStripeReturnsRefundWithoutId() {
        long paymentId = createPaidOnlinePayment().getIdPayment();
        stubSuccessfulPaymentIntent();
        stripeTestServer.stubFor(post(urlEqualTo("/v1/refunds")).willReturn(okJson("""
                {
                  "status": "succeeded",
                  "amount": 8000,
                  "currency": "pln",
                  "payment_intent": "pi_refund_test"
                }
                """)));

        RefundReconciliationRequiredException exception = assertThrows(RefundReconciliationRequiredException.class,
                () -> stripeRefundService.requestFullRefund(paymentId));

        assertInstanceOf(IllegalStateException.class, exception.getCause());
        assertEquals("Stripe refund response does not match the requested refund", exception.getCause().getMessage());
        assertEquals(RefundStatus.RECONCILIATION_REQUIRED, getRefund(paymentId).getRefundStatus());
        verifyRefundRequestCount(1);
    }

    private Payment createPaidOnlinePayment() {
        Offer selectedOffer = offerRepository.findAll()
                .stream()
                .findFirst()
                .orElseThrow();

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        Order order = Order.builder()
                .user(userRepository.findByEmail("johndoe@example.com").orElseThrow())
                .offer(selectedOffer)
                .bookedOffer(BookedOffer.from(selectedOffer))
                .orderDate(now)
                .visitDate(now.plusDays(30))
                .orderStatus(OrderStatus.NOWE)
                .build();

        Payment payment = Payment.builder()
                .paymentMethod(PaymentMethod.KARTA_ONLINE)
                .paymentStatus(PaymentStatus.OPLACONA)
                .stripePaymentIntentId(PAYMENT_INTENT_ID)
                .amount(PAYMENT_AMOUNT)
                .currency("PLN")
                .createdAt(now)
                .paidAt(now)
                .build();

        payment.setOrder(order);
        order.setPayment(payment);

        Order savedOrder = orderRepository.saveAndFlush(order);

        return savedOrder.getPayment();
    }

    private void stubSuccessfulPaymentIntent() {
        stripeTestServer.stubFor(
                get(urlEqualTo("/v1/payment_intents/" + PAYMENT_INTENT_ID))
                        .willReturn(okJson("""
                                {
                                  "id": "pi_refund_test",
                                  "status": "succeeded",
                                  "amount_received": 8000,
                                  "currency": "pln"
                                }
                                """)));
    }

    private void stubRefundResponse(String refundStatus) {
        stripeTestServer.stubFor(
                post(urlEqualTo("/v1/refunds"))
                        .willReturn(okJson("""
                                {
                                  "id": "re_test_123",
                                  "status": "%s",
                                  "amount": 8000,
                                  "currency": "pln",
                                  "payment_intent": "pi_refund_test"
                                }
                                """.formatted(refundStatus))));
    }

    private PaymentRefund getRefund(Long paymentId) {
        List<PaymentRefund> refunds = paymentRefundRepository
                .findAllByPayment_IdPaymentOrderByRequestedAtDesc(paymentId);

        assertEquals(1, refunds.size());

        return refunds.getFirst();
    }

    private void verifyRefundRequestCount(int expectedCount) {
        stripeTestServer.verify(
                expectedCount,
                postRequestedFor(urlEqualTo("/v1/refunds"))
                        .withHeader("Idempotency-Key", matching(".+"))
                        .withHeader(
                                "Authorization",
                                equalTo("Bearer sk_test_wiremock"))
                        .withRequestBody(containing("payment_intent=pi_refund_test"))
                        .withFormParam("amount", equalTo("8000")));
    }
}
