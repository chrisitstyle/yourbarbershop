package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.barbershopproject.barbershop.order.deletion.OrderDeletionCoordinator;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationCoordinator;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationResult;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.dto.OrderCreationResponseDTO;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.MissingPaymentException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.update.OrderUpdateCoordinator;
import pl.barbershopproject.barbershop.ordercreation.OrderCreationCompletionHandler;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.security.AuthenticatedUser;
import pl.barbershopproject.barbershop.security.CurrentUserProvider;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.createBookedOffer;
import static pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities.createOffer;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.*;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createAuthenticatedUser;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUser;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final Long IDEMPOTENCY_REQUEST_ID = 100L;
    private static final String IDEMPOTENCY_KEY = "order-service-test-key";
    private static final String REQUEST_HASH = "a".repeat(64);
    private static final String STRIPE_CHECKOUT_IDEMPOTENCY_KEY = "550e8400-e29b-41d4-a716-446655440000";

    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private UserRepository userRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderEvents orderEvents;
    @Mock
    private OrderCreationTransaction orderCreationTransaction;
    @Mock
    private IdempotencyRequestHasher idempotencyRequestHasher;
    @Spy
    private IdempotencyRetryExecutor idempotencyRetryExecutor;
    @Mock
    private OrderUpdateCoordinator orderUpdateCoordinator;
    @Mock
    private OrderCancellationCoordinator orderCancellationCoordinator;
    @Mock
    private OrderCreationCompletionHandler orderCreationCompletionHandler;
    @Mock
    private OrderDeletionCoordinator orderDeletionCoordinator;

    @Mock
    private PaymentRepository paymentRepository;

    @InjectMocks
    private OrderService orderService;

    private Order order;
    private User user;
    private Offer offer;
    private Payment defaultPayment;

    @BeforeEach
    void setUp() {
        offer = createOffer();
        user = createUser();

        defaultPayment = Payment.builder()
                .paymentMethod(PaymentMethod.GOTOWKA)
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .amount(offer.getCost())
                .build();

        order = orderBuilder()
                .idOrder(1L)
                .user(user)
                .offer(offer)
                .bookedOffer(createBookedOffer(offer))
                .orderDate(LocalDateTime.parse("2025-03-23T10:00:00"))
                .visitDate(LocalDateTime.parse("2025-03-24T12:00:00"))
                .orderStatus(OrderStatus.NOWE)
                .payment(defaultPayment)
                .build();
    }

    @Test
    void addOrder_ShouldReturnResponseWithoutCheckoutUrl_ForOfflinePayment() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        givenAuthenticatedUser();
        PaymentCheckoutRequest checkoutRequest = new PaymentCheckoutRequest(
                10L,
                PaymentMethod.GOTOWKA,
                PaymentStatus.NIE_WYMAGANA,
                null,
                offer.getCost(),
                "PLN",
                offer.getKind()
        );

        OrderCreationTransactionResult transactionResult = OrderCreationTransactionResult
                .resourceCreated(
                        IDEMPOTENCY_REQUEST_ID,
                        1L,
                        checkoutRequest);

        givenRequestHash(orderCreationDTO);

        when(orderCreationTransaction.create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        )).thenReturn(transactionResult);

        when(orderCreationCompletionHandler.complete(
                transactionResult)).thenReturn(null);

        OrderCreationResponseDTO result = orderService.addOrder(
                orderCreationDTO,
                IDEMPOTENCY_KEY);

        assertNotNull(result);
        assertEquals(1L, result.orderId());
        assertEquals(PaymentMethod.GOTOWKA, result.paymentMethod());
        assertEquals(PaymentStatus.NIE_WYMAGANA, result.paymentStatus());
        assertNull(result.checkoutUrl());

        verify(orderCreationTransaction).create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        );

        verify(orderCreationCompletionHandler).complete(
                transactionResult);
    }

    @Test
    void addOrder_ShouldReturnCheckoutUrl_ForOnlinePayment() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        givenAuthenticatedUser();
        PaymentCheckoutRequest checkoutRequest = new PaymentCheckoutRequest(
                10L,
                PaymentMethod.KARTA_ONLINE,
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                STRIPE_CHECKOUT_IDEMPOTENCY_KEY,
                offer.getCost(),
                "PLN",
                offer.getKind()
        );

        OrderCreationTransactionResult transactionResult = OrderCreationTransactionResult
                .resourceCreated(
                        IDEMPOTENCY_REQUEST_ID,
                        1L,
                        checkoutRequest);

        String checkoutUrl = "https://checkout.stripe.com/c/pay/cs_test_123";

        givenRequestHash(orderCreationDTO);

        when(orderCreationTransaction.create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        )).thenReturn(transactionResult);

        when(orderCreationCompletionHandler.complete(
                transactionResult)).thenReturn(checkoutUrl);

        OrderCreationResponseDTO result = orderService.addOrder(
                orderCreationDTO,
                IDEMPOTENCY_KEY);

        assertNotNull(result);
        assertEquals(1L, result.orderId());
        assertEquals(PaymentMethod.KARTA_ONLINE, result.paymentMethod());
        assertEquals(
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                result.paymentStatus()
        );
        assertEquals(checkoutUrl, result.checkoutUrl());

        verify(orderCreationTransaction).create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        );

        verify(orderCreationCompletionHandler).complete(
                transactionResult);
    }

    @Test
    void addOrder_ShouldRetryWithSameArgumentsAndCompleteOnce_WhenRegistrationCollides() {
        OrderCreationDTO request = createOrderCreationDTO();
        givenAuthenticatedUser();
        givenRequestHash(request);
        var checkout = new PaymentCheckoutRequest(
                10L, PaymentMethod.GOTOWKA, PaymentStatus.NIE_WYMAGANA, null, offer.getCost(), "PLN", offer.getKind());
        var transactionResult = OrderCreationTransactionResult.resourceCreated(
                IDEMPOTENCY_REQUEST_ID, 1L, checkout);
        when(orderCreationTransaction.create(request, user, IDEMPOTENCY_KEY, REQUEST_HASH))
                .thenThrow(IdempotencyRequestCollisionException.class)
                .thenReturn(transactionResult);

        var response = orderService.addOrder(request, IDEMPOTENCY_KEY);

        assertEquals(1L, response.orderId());
        verify(idempotencyRequestHasher).hash(any(Object[].class));
        verify(orderCreationTransaction, times(2)).create(
                same(request), same(user), eq(IDEMPOTENCY_KEY), eq(REQUEST_HASH));
        verify(orderCreationCompletionHandler).complete(transactionResult);
        verifyNoMoreInteractions(orderCreationCompletionHandler);
    }

    @Test
    void addOrder_ShouldReportConflictWithoutCompletion_WhenBothAttemptsCollide() {
        OrderCreationDTO request = createOrderCreationDTO();
        givenAuthenticatedUser();
        givenRequestHash(request);
        when(orderCreationTransaction.create(request, user, IDEMPOTENCY_KEY, REQUEST_HASH))
                .thenThrow(IdempotencyRequestCollisionException.class);

        var conflict = assertThrows(IdempotencyConflictException.class,
                () -> orderService.addOrder(request, IDEMPOTENCY_KEY));

        assertEquals(IdempotencyConflictException.alreadyProcessing().getMessage(), conflict.getMessage());
        verify(orderCreationTransaction, times(2)).create(request, user, IDEMPOTENCY_KEY, REQUEST_HASH);
        verifyNoInteractions(orderCreationCompletionHandler);
    }

    @Test
    void addOrder_ShouldNotRetryCreation_WhenCompletionThrowsCollision() {
        OrderCreationDTO request = createOrderCreationDTO();
        givenAuthenticatedUser();
        givenRequestHash(request);
        var transactionResult = OrderCreationTransactionResult.inProgress(IDEMPOTENCY_REQUEST_ID);
        var collision = new IdempotencyRequestCollisionException("Collision during completion", null);
        when(orderCreationTransaction.create(request, user, IDEMPOTENCY_KEY, REQUEST_HASH))
                .thenReturn(transactionResult);
        when(orderCreationCompletionHandler.complete(transactionResult)).thenThrow(collision);

        assertSame(collision, assertThrows(IdempotencyRequestCollisionException.class,
                () -> orderService.addOrder(request, IDEMPOTENCY_KEY)));

        verify(orderCreationTransaction).create(request, user, IDEMPOTENCY_KEY, REQUEST_HASH);
        verify(orderCreationCompletionHandler).complete(transactionResult);
    }

    @Test
    void addOrder_ShouldNotCreateCheckout_WhenTransactionFails() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        givenAuthenticatedUser();
        givenRequestHash(orderCreationDTO);

        when(orderCreationTransaction.create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        )).thenThrow(new OfferNotFoundException(orderCreationDTO.idOffer()));

        OfferNotFoundException exception = assertThrows(
                OfferNotFoundException.class,
                () -> orderService.addOrder(
                        orderCreationDTO,
                        IDEMPOTENCY_KEY
                )
        );

        assertEquals(
                "Oferta o ID: "
                        + orderCreationDTO.idOffer()
                        + " nie istnieje",
                exception.getMessage()
        );

        verify(orderCreationTransaction).create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        );

        verifyNoInteractions(orderCreationCompletionHandler);
    }

    @Test
    void addOrder_ShouldReturnStoredResponse_WhenRequestIsCompleted() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        givenAuthenticatedUser();
        givenRequestHash(orderCreationDTO);
        PaymentCheckoutRequest checkoutRequest = new PaymentCheckoutRequest(
                10L,
                PaymentMethod.KARTA_ONLINE,
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                STRIPE_CHECKOUT_IDEMPOTENCY_KEY,
                offer.getCost(),
                "PLN",
                offer.getKind()
        );

        String checkoutUrl = "https://checkout.stripe.com/c/pay/cs_test_123";

        OrderCreationTransactionResult transactionResult = OrderCreationTransactionResult.completed(
                IDEMPOTENCY_REQUEST_ID,
                1L,
                checkoutRequest,
                checkoutUrl);

        when(orderCreationTransaction.create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        )).thenReturn(transactionResult);

        when(orderCreationCompletionHandler.complete(
                transactionResult)).thenReturn(checkoutUrl);

        OrderCreationResponseDTO result = orderService.addOrder(
                orderCreationDTO,
                IDEMPOTENCY_KEY
        );

        assertEquals(1L, result.orderId());
        assertEquals(PaymentMethod.KARTA_ONLINE, result.paymentMethod());
        assertEquals(
                PaymentStatus.OCZEKUJE_NA_PLATNOSC,
                result.paymentStatus()
        );
        assertEquals(checkoutUrl, result.checkoutUrl());

        verify(orderCreationCompletionHandler).complete(transactionResult);
    }

    @Test
    void addOrder_ShouldRejectRequest_WhenSameKeyIsStillProcessing() {
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();

        givenAuthenticatedUser();
        givenRequestHash(orderCreationDTO);

        OrderCreationTransactionResult transactionResult = OrderCreationTransactionResult
                .inProgress(IDEMPOTENCY_REQUEST_ID);

        when(orderCreationTransaction.create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH
        )).thenReturn(transactionResult);

        when(orderCreationCompletionHandler.complete(
                transactionResult
        )).thenThrow(
                new IdempotencyConflictException(
                        "Żądanie z tym Idempotency-Key jest nadal przetwarzane"));

        IdempotencyConflictException exception = assertThrows(
                IdempotencyConflictException.class,
                () -> orderService.addOrder(
                        orderCreationDTO,
                        IDEMPOTENCY_KEY));

        assertEquals(
                "Żądanie z tym Idempotency-Key jest nadal przetwarzane",
                exception.getMessage());

        verify(orderCreationTransaction).create(
                orderCreationDTO,
                user,
                IDEMPOTENCY_KEY,
                REQUEST_HASH);

        verify(orderCreationCompletionHandler).complete(
                transactionResult);
    }

    @Test
    void getAllOrders_ShouldReturnListOfOrderDTOs() {
        when(orderRepository.findAll()).thenReturn(List.of(order));

        List<OrderDTO> result = orderService.getAllOrders();

        assertEquals(1, result.size());
        assertEquals(order.getIdOrder(), result.getFirst().idOrder());
        assertEquals(order.getBookedOffer().getName(), result.getFirst().offer().kind());
        assertEquals(order.getBookedOffer().getPrice(), result.getFirst().offer().cost());

        verify(orderRepository).findAll();
    }

    @Test
    void getSingleOrder_ShouldReturnOrderDTO_WhenOrderExists() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        OrderDTO result = orderService.getSingleOrder(1L);

        assertNotNull(result);
        assertEquals(order.getIdOrder(), result.idOrder());
        assertEquals(order.getBookedOffer().getName(), result.offer().kind());
        assertEquals(order.getBookedOffer().getPrice(), result.offer().cost());

        verify(orderRepository).findById(1L);
    }

    @Test
    void getSingleOrder_ShouldThrowException_WhenOrderNotFound() {
        when(orderRepository.findById(2L))
                .thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(
                OrderNotFoundException.class,
                () -> orderService.getSingleOrder(2L));

        assertEquals("Zamówienie o ID: 2 nie istnieje", exception.getMessage());

        verify(orderRepository).findById(2L);
    }

    @Test
    void getOrdersByStatus_ShouldReturnFilteredOrders() {
        when(orderRepository.findOrdersByStatus(OrderStatus.NOWE)).thenReturn(List.of(order));

        List<OrderDTO> result = orderService.getOrdersByStatus("NOWE");

        assertEquals(1, result.size());
        assertEquals(OrderStatus.NOWE, result.getFirst().orderStatus());

        verify(orderRepository).findOrdersByStatus(OrderStatus.NOWE);
    }

    @Test
    void getOrdersByStatus_ShouldReturnFilteredOrders_WhenStatusHasLowerCaseLetters() {
        when(orderRepository.findOrdersByStatus(OrderStatus.NOWE)).thenReturn(List.of(order));

        List<OrderDTO> result = orderService.getOrdersByStatus("nowe");

        assertEquals(1, result.size());
        assertEquals(OrderStatus.NOWE, result.getFirst().orderStatus());

        verify(orderRepository).findOrdersByStatus(OrderStatus.NOWE);
    }

    @Test
    void getOrdersByStatus_ShouldThrowException_ForInvalidStatus() {
        InvalidOrderStatusException exception = assertThrows(InvalidOrderStatusException.class,
                () -> orderService.getOrdersByStatus("invalid"));

        assertEquals("Dostępne statusy zamówienia: [NOWE, ZREALIZOWANE, ANULOWANE]", exception.getMessage());

        verify(orderRepository, never()).findOrdersByStatus(any());
    }

    @Test
    void updateOrder_ShouldUpdateExistingOrder() {
        OrderUpdatedRequestDTO request = createOrderUpdatedRequestDTO();

        var previousStart = order.getVisitDate();
        OrderStatus currentOrderStatus = order.getOrderStatus();

        OrderUpdateResult updateResult = new OrderUpdateResult(
                currentOrderStatus,
                request.orderStatus());

        when(orderRepository.findForUpdateByIdOrder(1L))
                .thenReturn(Optional.of(order));

        when(orderUpdateCoordinator.prepareUpdate(
                order,
                defaultPayment,
                request.idOffer(),
                request.visitDate(),
                request.orderStatus()
        )).thenReturn(updateResult);

        when(orderRepository.save(order))
                .thenReturn(order);

        OrderDTO result = orderService.updateOrder(request, 1L);

        assertNotNull(result);

        assertAll(
                () -> assertEquals(
                        order.getIdOrder(),
                        result.idOrder()),
                () -> assertEquals(
                        user.getIdUser(),
                        result.user().idUser()),
                () -> assertEquals(
                        request.visitDate(),
                        result.visitDate()),
                () -> assertEquals(
                        request.orderStatus(),
                        result.orderStatus()));

        verify(orderUpdateCoordinator).prepareUpdate(
                order,
                defaultPayment,
                request.idOffer(),
                request.visitDate(),
                request.orderStatus());

        verify(orderRepository).save(order);

        verify(orderEvents).updated(
                order,
                currentOrderStatus, previousStart);
    }

    @Test
    void updateOrder_ShouldUseTargetStatusReturnedByCoordinator() {
        LocalDateTime targetVisitDate = LocalDateTime.parse("2025-03-26T10:00:00");

        OrderUpdatedRequestDTO request = new OrderUpdatedRequestDTO(
                offer.getIdOffer(),
                targetVisitDate,
                null, 0L);

        var previousStart = order.getVisitDate();
        OrderStatus currentOrderStatus = order.getOrderStatus();

        OrderUpdateResult updateResult = new OrderUpdateResult(
                currentOrderStatus,
                currentOrderStatus);

        when(orderRepository.findForUpdateByIdOrder(1L))
                .thenReturn(Optional.of(order));

        when(orderUpdateCoordinator.prepareUpdate(
                order,
                defaultPayment,
                request.idOffer(),
                request.visitDate(),
                null
        )).thenReturn(updateResult);

        when(orderRepository.save(order))
                .thenReturn(order);

        OrderDTO result = orderService.updateOrder(
                request,
                1L);

        assertNotNull(result);
        assertEquals(targetVisitDate, result.visitDate());
        assertEquals(
                currentOrderStatus,
                result.orderStatus()
        );

        verify(orderUpdateCoordinator).prepareUpdate(
                order,
                defaultPayment,
                request.idOffer(),
                request.visitDate(),
                null
        );

        verify(orderRepository).save(order);

        verify(orderEvents).updated(
                order,
                currentOrderStatus, previousStart
        );
    }

    @Test
    void updateOrder_ShouldThrowException_WhenOrderNotFound() {
        OrderUpdatedRequestDTO request = createOrderUpdatedRequestDTO();

        when(orderRepository.findForUpdateByIdOrder(2L)).thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(OrderNotFoundException.class,
                () -> orderService.updateOrder(request, 2L));

        assertEquals("Zamówienie o ID: 2 nie istnieje", exception.getMessage());

        verify(orderRepository).findForUpdateByIdOrder(2L);

        verifyNoInteractions(
                orderUpdateCoordinator,
                orderDeletionCoordinator,
                orderEvents);

        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void updateOrder_ShouldThrowExceptionWhenPaymentIsMissing() {
        OrderUpdatedRequestDTO request = createOrderUpdatedRequestDTO();

        order.setPayment(null);

        when(orderRepository.findForUpdateByIdOrder(1L))
                .thenReturn(Optional.of(order));

        MissingPaymentException exception = assertThrows(
                MissingPaymentException.class,
                () -> orderService.updateOrder(
                        request,
                        1L
                )
        );

        assertEquals(
                "Zamówienie o ID 1 nie ma powiązanej płatności",
                exception.getMessage()
        );

        verifyNoInteractions(
                orderUpdateCoordinator,
                orderDeletionCoordinator,
                orderEvents);

        verify(orderRepository,
                never()).save(any(Order.class));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = 15L)
    void prepareAdminCancellation_ShouldLockPaymentBeforeOrderAndPublishCancellation(Long refundId) {
        Order lockedOrder = spy(order);
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(lockedOrder));
        when(orderCancellationCoordinator.prepareAdminCancellation(lockedOrder, defaultPayment))
                .thenReturn(new OrderCancellationResult(refundId, OrderStatus.NOWE));

        assertEquals(refundId, orderService.prepareAdminCancellation(1L, 0L));

        InOrder sequence = inOrder(paymentRepository, orderRepository, lockedOrder,
                orderCancellationCoordinator, orderEvents);
        sequence.verify(paymentRepository).findForUpdateByOrder_IdOrder(1L);
        sequence.verify(orderRepository).findForUpdateByIdOrder(1L);
        sequence.verify(lockedOrder).getPayment();
        sequence.verify(orderCancellationCoordinator).prepareAdminCancellation(lockedOrder, defaultPayment);
        sequence.verify(lockedOrder).setOrderStatus(OrderStatus.ANULOWANE);
        sequence.verify(orderEvents).updated(lockedOrder, OrderStatus.NOWE);
        assertEquals(OrderStatus.ANULOWANE, lockedOrder.getOrderStatus());
    }

    @Test
    void prepareAdminCancellation_ShouldRejectMissingOrderBeforePreparation() {
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.empty());

        assertThrows(OrderNotFoundException.class, () -> orderService.prepareAdminCancellation(1L, 0L));

        verifyNoInteractions(orderCancellationCoordinator, orderEvents);
    }

    @Test
    void prepareAdminCancellation_ShouldIdentifyOrderWhenPaymentIsMissing() {
        order.setPayment(null);
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(order));

        MissingPaymentException failure = assertThrows(MissingPaymentException.class,
                () -> orderService.prepareAdminCancellation(1L, 0L));

        assertEquals("Zamówienie o ID 1 nie ma powiązanej płatności", failure.getMessage());
        assertEquals(OrderStatus.NOWE, order.getOrderStatus());
        verifyNoInteractions(orderCancellationCoordinator, orderEvents);
    }

    @ParameterizedTest
    @MethodSource("cancellationFailures")
    void prepareAdminCancellation_ShouldPreserveOrderAndSkipEventWhenPreparationFails(RuntimeException failure) {
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(order));
        when(orderCancellationCoordinator.prepareAdminCancellation(order, defaultPayment)).thenThrow(failure);

        assertSame(failure, assertThrows(failure.getClass(), () -> orderService.prepareAdminCancellation(1L, 0L)));

        assertEquals(OrderStatus.NOWE, order.getOrderStatus());
        verifyNoInteractions(orderEvents);
    }

    private static List<RuntimeException> cancellationFailures() {
        return List.of(new OrderStatusChangeNotAllowedException("Cancellation rejected"),
                new RefundAlreadyExistsException());
    }

    @Test
    void deleteOrderById_ShouldDeleteExistingOrder() {
        Order lockedOrder = spy(order);
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(lockedOrder));

        orderService.deleteOrderById(1L);

        InOrder sequence = inOrder(paymentRepository, orderRepository, lockedOrder,
                orderDeletionCoordinator, orderEvents);
        sequence.verify(paymentRepository).findForUpdateByOrder_IdOrder(1L);
        sequence.verify(orderRepository).findForUpdateByIdOrder(1L);
        sequence.verify(lockedOrder).getPayment();
        sequence.verify(orderDeletionCoordinator).prepareDeletion(lockedOrder, defaultPayment);
        sequence.verify(orderRepository).delete(lockedOrder);
        sequence.verify(orderEvents).deleted(1L);
    }

    @Test
    void deleteOrderById_ShouldStopBeforePreparation_WhenPaymentIsMissing() {
        order.setPayment(null);
        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(order));

        assertThrows(MissingPaymentException.class, () -> orderService.deleteOrderById(1L));

        verifyNoInteractions(orderDeletionCoordinator, orderEvents);
        verify(orderRepository, never()).delete(any(Order.class));
    }

    @Test
    void deleteOrderById_ShouldThrowException_WhenOrderNotExists() {
        when(orderRepository.findForUpdateByIdOrder(2L)).thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(OrderNotFoundException.class,
                () -> orderService.deleteOrderById(2L));

        assertEquals("Zamówienie o ID: 2 nie istnieje", exception.getMessage());

        verify(orderRepository).findForUpdateByIdOrder(2L);

        verifyNoInteractions(orderDeletionCoordinator, orderEvents);

        verify(orderRepository, never()).delete(any(Order.class));
    }

    @Test
    void deleteOrderById_ShouldNotDeleteOrder_WhenPaymentIsOnline() {
        defaultPayment.setPaymentMethod(PaymentMethod.KARTA_ONLINE);
        defaultPayment.setPaymentStatus(PaymentStatus.OPLACONA);

        when(orderRepository.findForUpdateByIdOrder(1L)).thenReturn(Optional.of(order));

        doThrow(new OrderDeletionNotAllowedException())
                .when(orderDeletionCoordinator)
                .prepareDeletion(order, defaultPayment);

        assertThrows(OrderDeletionNotAllowedException.class,
                () -> orderService.deleteOrderById(1L));

        verify(orderRepository, never()).delete(any(Order.class));
        verify(orderDeletionCoordinator).prepareDeletion(order, defaultPayment);
        verifyNoInteractions(orderEvents);
    }

    @Test
    void addOrder_ShouldThrowException_WhenAuthenticatedUserDoesNotExist() {
        // given
        OrderCreationDTO orderCreationDTO = createOrderCreationDTO();
        AuthenticatedUser authenticatedUser = createAuthenticatedUser();

        when(currentUserProvider.getCurrentUser())
                .thenReturn(authenticatedUser);

        when(userRepository.findById(authenticatedUser.userId()))
                .thenReturn(Optional.empty());

        // when, then
        UserNotFoundException exception = assertThrows(
                UserNotFoundException.class,
                () -> orderService.addOrder(
                        orderCreationDTO,
                        IDEMPOTENCY_KEY
                )
        );

        assertEquals("Użytkownik o podanym ID nie istnieje",
                exception.getMessage());

        verify(currentUserProvider).getCurrentUser();
        verify(userRepository).findById(authenticatedUser.userId());

        verifyNoInteractions(
                orderCreationTransaction,
                orderCreationCompletionHandler);
    }

    private void givenRequestHash(
            OrderCreationDTO orderCreationDTO
    ) {
        when(idempotencyRequestHasher.hash(
                "order-creation-v1",
                "idOffer",
                orderCreationDTO.idOffer(),
                "visitDate",
                orderCreationDTO.visitDate(),
                "paymentMethod",
                orderCreationDTO.paymentMethod().name()
        )).thenReturn(REQUEST_HASH);
    }

    private void givenAuthenticatedUser() {
        AuthenticatedUser authenticatedUser = createAuthenticatedUser();

        when(currentUserProvider.getCurrentUser())
                .thenReturn(authenticatedUser);

        when(userRepository.findById(authenticatedUser.userId()))
                .thenReturn(Optional.of(user));
    }
}
