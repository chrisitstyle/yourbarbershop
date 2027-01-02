package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.idempotency.IdempotencyResolution;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationProperties;
import pl.barbershopproject.barbershop.user.User;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.createOffer;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.createOrderCreationDTO;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUser;

@ExtendWith(MockitoExtension.class)
class OrderCreationTransactionServiceTest {

    private static final Long IDEMPOTENCY_REQUEST_ID = 100L;
    private static final Long ORDER_ID = 1L;
    private static final Long PAYMENT_ID = 10L;
    private static final String IDEMPOTENCY_KEY = "order-transaction-test-key";
    private static final String REQUEST_HASH = "a".repeat(64);
    private static final String CHECKOUT_URL = "https://checkout.stripe.com/c/pay/cs_test_123";
    private static final Instant TEST_INSTANT = Instant.parse("2026-01-16T12:00:00Z");

    private static final PaymentCreationContext CASH_PAYMENT =
            new PaymentCreationContext(PaymentMethod.GOTOWKA, TEST_INSTANT, null);

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OfferQuery offerQuery;
    @Mock
    private AppointmentReservation appointmentReservation;
    @Mock
    private PaymentCreator paymentCreator;
    @Mock
    private OrderEvents orderEvents;
    @Mock
    private IdempotencyRequestManager idempotencyRequestManager;

    private OrderCreationTransactionService orderCreationTransactionService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(TEST_INSTANT, BUSINESS_ZONE);
        CheckoutReconciliationProperties checkoutProperties = new CheckoutReconciliationProperties(
                Duration.ofMinutes(15), Duration.ofMinutes(1), 50, 6, Duration.ofMinutes(2), Duration.ofHours(1));

        orderCreationTransactionService = new OrderCreationTransactionService(
                        orderRepository,
                        offerQuery,
                        appointmentReservation,
                        paymentCreator,
                        orderEvents,
                        idempotencyRequestManager,
                        new AppointmentBookingPolicy(clock),
                        new PaymentDeadlinePolicy(clock, checkoutProperties)
                );
    }

    @Test
    void create_ShouldPersistOrderCreatePaymentAndReturnTransactionResult() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        Offer offer = createOffer();
        User user = createUser();

        Payment payment = Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(orderCreationDTO.paymentMethod())
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .amount(offer.getCost())
                .currency("PLN")
                .build();

        PaymentCheckoutRequest checkoutRequest = new PaymentCheckoutRequest(
                        PAYMENT_ID,
                        orderCreationDTO.paymentMethod(),
                        PaymentStatus.NIE_WYMAGANA,
                        null,
                        offer.getCost(),
                        "PLN",
                        offer.getKind());

        PaymentCreationResult paymentCreationResult = new PaymentCreationResult(
                        payment,
                        checkoutRequest
                );

        givenNewIdempotencyRequest(user);

        when(offerQuery.getRequiredOffer(
                orderCreationDTO.idOffer()
        )).thenReturn(offer);

        givenRepositorySavesOrderWithId();

        when(paymentCreator.createForOrder(
                any(Order.class),
                eq(CASH_PAYMENT)
        )).thenReturn(paymentCreationResult);

        OrderCreationTransactionResult result =
                orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                );

        assertThat(result.idempotencyRequestId())
                .isEqualTo(IDEMPOTENCY_REQUEST_ID);

        assertThat(result.resolution())
                .isEqualTo(IdempotencyResolution.RESOURCE_CREATED);

        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.checkoutRequest())
                .isSameAs(checkoutRequest);

        ArgumentCaptor<Order> orderCaptor =
                ArgumentCaptor.forClass(Order.class);

        verify(orderRepository).save(orderCaptor.capture());

        Order savedOrder = orderCaptor.getValue();

        assertThat(savedOrder.getIdOrder()).isEqualTo(ORDER_ID);
        assertThat(savedOrder.getUser()).isSameAs(user);
        assertThat(savedOrder.getOffer()).isSameAs(offer);
        assertThat(savedOrder.getVisitDate())
                .isEqualTo(orderCreationDTO.visitDate());

        assertThat(savedOrder.getBookedOffer()).isNotNull();
        assertThat(savedOrder.getBookedOffer().getName())
                .isEqualTo(offer.getKind());

        assertThat(savedOrder.getBookedOffer().getPrice())
                .isEqualByComparingTo(offer.getCost());

        verify(idempotencyRequestManager)
                .startOrderCreation(
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH,
                        user.getIdUser()
                );

        verify(offerQuery)
                .getRequiredOffer(orderCreationDTO.idOffer());

        verify(appointmentReservation)
                .reserveSlot(any(Order.class), any(AppointmentBookingPolicy.BookingWindow.class));

        verify(paymentCreator).createForOrder(
                savedOrder,
                CASH_PAYMENT
        );

        verify(orderEvents).created(
                savedOrder,
                payment
        );

        verifyNoMoreInteractions(offerQuery, appointmentReservation, orderEvents);

        verify(idempotencyRequestManager)
                .markResourceCreated(
                        IDEMPOTENCY_REQUEST_ID,
                        ORDER_ID,
                        checkoutRequest
                );
    }

    @ParameterizedTest
    @CsvSource(value = {
            "admin@example.com, true",
            "admin@example.com, false",
            "'', true",
            "NULL, false"
    }, nullValues = "NULL")
    void bookForAdminUsesLockedOfferAdminGridAndAdminEvents(String actorEmail, boolean sendConfirmation) {
        OrderCreationDTO request = createOrderCreationDTO();
        User customer = createUser();
        Offer offer = createOffer();
        Payment payment = Payment.builder()
                .idPayment(PAYMENT_ID)
                .paymentMethod(request.paymentMethod())
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .amount(offer.getCost())
                .currency("PLN")
                .build();
        PaymentCreationResult paymentResult = new PaymentCreationResult(payment, createCheckoutRequest(request));

        when(offerQuery.getOfferForAdminBooking(request.idOffer())).thenReturn(offer);
        givenRepositorySavesOrderWithId();
        when(paymentCreator.createForOrder(any(Order.class), eq(CASH_PAYMENT)))
                .thenReturn(paymentResult);

        PaymentCreationResult bookingPayment = orderCreationTransactionService.bookForAdmin(
                request, customer, actorEmail, sendConfirmation
        );

        assertThat(bookingPayment).isSameAs(paymentResult);

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        InOrder steps = inOrder(offerQuery, orderRepository, appointmentReservation, paymentCreator, orderEvents);
        steps.verify(offerQuery).getOfferForAdminBooking(request.idOffer());
        steps.verify(orderRepository).save(orderCaptor.capture());

        Order savedOrder = orderCaptor.getValue();
        assertThat(savedOrder.getOffer()).isSameAs(offer);
        assertThat(savedOrder.getBookedOffer().getPrice()).isEqualByComparingTo(offer.getCost());
        steps.verify(appointmentReservation)
                .reserveAdminSlot(eq(savedOrder), any(AppointmentBookingPolicy.BookingWindow.class));
        steps.verify(paymentCreator).createForOrder(savedOrder, CASH_PAYMENT);
        steps.verify(orderEvents).createdByAdmin(savedOrder, payment, actorEmail, sendConfirmation);

        verifyNoMoreInteractions(offerQuery, appointmentReservation, orderEvents);
        verifyNoInteractions(idempotencyRequestManager);
    }

    /** The clock shows 2026-01-16 13:00 in Warsaw. */
    @ParameterizedTest
    @ValueSource(strings = {"2026-01-16T13:00", "2026-01-16T12:55", "2025-02-05T10:00", "0000-02-29T10:00",
            "-2026-02-05T10:00"})
    void bookForAdminRejectsAnElapsedStartBeforeSaving(LocalDateTime start) {
        OrderCreationDTO request = new OrderCreationDTO(1L, start, PaymentMethod.GOTOWKA);
        User customer = createUser();
        when(offerQuery.getOfferForAdminBooking(1L)).thenReturn(createOffer());

        assertThatThrownBy(() -> orderCreationTransactionService.bookForAdmin(
                request, customer, "admin@example.com", true))
                .isInstanceOf(InvalidAppointmentRequestException.class)
                .hasMessage("Wybierz przyszły termin zgodny z siatką godzin pracy salonu");

        verifyNoInteractions(orderRepository, appointmentReservation, paymentCreator, orderEvents);
    }

    @Test
    void create_ShouldReturnStoredResourceWithoutCreatingAnotherOrder() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        User user = createUser();

        PaymentCheckoutRequest checkoutRequest = createCheckoutRequest(orderCreationDTO);

        when(idempotencyRequestManager.startOrderCreation(
                IDEMPOTENCY_KEY,
                REQUEST_HASH,
                user.getIdUser()
        )).thenReturn(new IdempotencyRequestResult(
                IDEMPOTENCY_REQUEST_ID,
                IdempotencyResolution.RESOURCE_CREATED,
                ORDER_ID,
                checkoutRequest,
                null
        ));

        OrderCreationTransactionResult result = orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                );

        assertThat(result.resolution())
                .isEqualTo(IdempotencyResolution.RESOURCE_CREATED);

        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.checkoutRequest())
                .isEqualTo(checkoutRequest);

        verifyNoInteractions(
                offerQuery,
                appointmentReservation,
                orderRepository,
                paymentCreator,
                orderEvents
        );

        verify(idempotencyRequestManager, never())
                .markResourceCreated(
                        any(),
                        any(),
                        any()
                );
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-17T17:00", "2030-01-15T12:00"})
    void create_ShouldReturnCompletedResultWithoutCreatingAnotherOrder(String originalStart) {
        // A completed request can refer to a visit booked before the horizon was introduced.
        var original = createOrderCreationDTO();
        var orderCreationDTO = new OrderCreationDTO(original.idOffer(),
                LocalDateTime.parse(originalStart), original.paymentMethod());
        User user = createUser();

        PaymentCheckoutRequest checkoutRequest =
                createCheckoutRequest(orderCreationDTO);

        when(idempotencyRequestManager.startOrderCreation(
                IDEMPOTENCY_KEY,
                REQUEST_HASH,
                user.getIdUser()
        )).thenReturn(new IdempotencyRequestResult(
                IDEMPOTENCY_REQUEST_ID,
                IdempotencyResolution.COMPLETED,
                ORDER_ID,
                checkoutRequest,
                CHECKOUT_URL
        ));

        OrderCreationTransactionResult result = orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                );

        assertThat(result.resolution())
                .isEqualTo(IdempotencyResolution.COMPLETED);

        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.checkoutUrl())
                .isEqualTo(CHECKOUT_URL);

        verifyNoInteractions(
                offerQuery,
                appointmentReservation,
                orderRepository,
                paymentCreator,
                orderEvents
        );

        verify(idempotencyRequestManager, never())
                .markResourceCreated(
                        any(),
                        any(),
                        any()
                );
    }

    @Test
    void create_ShouldNotReserveSlot_WhenOfferDoesNotExist() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        User user = createUser();

        givenNewIdempotencyRequest(user);

        when(offerQuery.getRequiredOffer(
                orderCreationDTO.idOffer()
        )).thenThrow(new OfferNotFoundException(orderCreationDTO.idOffer()));

        assertThatThrownBy(() -> orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                )
        )
                .isInstanceOf(OfferNotFoundException.class)
                .hasMessage(
                        "Oferta o ID: "
                                + orderCreationDTO.idOffer()
                                + " nie istnieje"
                );

        verify(offerQuery)
                .getRequiredOffer(orderCreationDTO.idOffer());

        verifyNoInteractions(
                appointmentReservation,
                orderRepository,
                paymentCreator,
                orderEvents
        );

        verify(idempotencyRequestManager, never())
                .markResourceCreated(
                        any(),
                        any(),
                        any()
                );
    }

    @Test
    void create_ShouldRollBackOrder_WhenAppointmentSlotIsTaken() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        Offer offer = createOffer();
        User user = createUser();

        givenNewIdempotencyRequest(user);

        when(offerQuery.getRequiredOffer(
                orderCreationDTO.idOffer()
        )).thenReturn(offer);

        givenRepositorySavesOrderWithId();
        doThrow(new AppointmentSlotTakenException(
                orderCreationDTO.visitDate()
        ))
                .when(appointmentReservation)
                .reserveSlot(any(Order.class), any(AppointmentBookingPolicy.BookingWindow.class));

        assertThatThrownBy(() -> orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                )
        ).isInstanceOf(AppointmentSlotTakenException.class);

        verify(offerQuery)
                .getRequiredOffer(orderCreationDTO.idOffer());

        verify(appointmentReservation)
                .reserveSlot(any(Order.class), any(AppointmentBookingPolicy.BookingWindow.class));

        verify(orderRepository).save(any(Order.class));
        verifyNoInteractions(
                paymentCreator,
                orderEvents
        );

        verify(idempotencyRequestManager, never())
                .markResourceCreated(
                        any(),
                        any(),
                        any()
                );
    }

    @Test
    void create_ShouldNotPublishEvent_WhenPaymentCreationFails() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        Offer offer = createOffer();
        User user = createUser();

        givenNewIdempotencyRequest(user);

        when(offerQuery.getRequiredOffer(
                orderCreationDTO.idOffer()
        )).thenReturn(offer);

        givenRepositorySavesOrderWithId();

        when(paymentCreator.createForOrder(
                any(Order.class),
                eq(CASH_PAYMENT)
        )).thenThrow(new IllegalStateException(
                "Nie udało się utworzyć płatności"
        ));

        assertThatThrownBy(() ->
                orderCreationTransactionService.create(
                        orderCreationDTO,
                        user,
                        IDEMPOTENCY_KEY,
                        REQUEST_HASH
                )
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "Nie udało się utworzyć płatności"
                );

        verify(appointmentReservation)
                .reserveSlot(any(Order.class), any(AppointmentBookingPolicy.BookingWindow.class));

        verify(orderRepository)
                .save(any(Order.class));

        verify(paymentCreator).createForOrder(
                any(Order.class),
                eq(CASH_PAYMENT)
        );

        verify(orderEvents, never()).created(
                any(Order.class),
                any(Payment.class)
        );

        verify(idempotencyRequestManager, never())
                .markResourceCreated(
                        any(),
                        any(),
                        any()
                );
    }

    private void givenNewIdempotencyRequest(User user) {
        when(idempotencyRequestManager.startOrderCreation(
                IDEMPOTENCY_KEY,
                REQUEST_HASH,
                user.getIdUser()
        )).thenReturn(new IdempotencyRequestResult(
                IDEMPOTENCY_REQUEST_ID,
                IdempotencyResolution.NEW,
                null,
                null,
                null
        ));
    }

    private PaymentCheckoutRequest createCheckoutRequest(
            OrderCreationDTO orderCreationDTO
    ) {
        Offer offer = createOffer();

        return new PaymentCheckoutRequest(
                PAYMENT_ID,
                orderCreationDTO.paymentMethod(),
                PaymentStatus.NIE_WYMAGANA,
                null,
                offer.getCost(),
                "PLN",
                offer.getKind()
        );
    }

    private void givenRepositorySavesOrderWithId() {
        when(orderRepository.save(any(Order.class)))
                .thenAnswer(invocation -> {
                    Order savedOrder = invocation.getArgument(0);
                    savedOrder.setIdOrder(ORDER_ID);
                    return savedOrder;
                });
    }
}
