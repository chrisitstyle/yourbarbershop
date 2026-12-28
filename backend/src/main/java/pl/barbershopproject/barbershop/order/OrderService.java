package pl.barbershopproject.barbershop.order;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationCoordinator;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationResult;
import pl.barbershopproject.barbershop.order.deletion.OrderDeletionCoordinator;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.dto.OrderCreationResponseDTO;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.order.exception.MissingPaymentException;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.update.OrderUpdateCoordinator;
import pl.barbershopproject.barbershop.ordercreation.OrderCreationCompletionHandler;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.security.AuthenticatedUser;
import pl.barbershopproject.barbershop.security.CurrentUserProvider;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

@Service
@RequiredArgsConstructor
class OrderService {

    private final CurrentUserProvider currentUserProvider;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final OrderEvents orderEvents;
    private final OrderCreationTransaction orderCreationTransaction;
    private final IdempotencyRequestHasher idempotencyRequestHasher;
    private final IdempotencyRetryExecutor idempotencyRetryExecutor;
    private final OrderUpdateCoordinator orderUpdateCoordinator;
    private final OrderCreationCompletionHandler orderCreationCompletionHandler;
    private final OrderDeletionCoordinator orderDeletionCoordinator;
    private final OrderCancellationCoordinator orderCancellationCoordinator;

    /**
     * Creates a booking or resumes its checkout. Successful completed retries refresh cached views
     * without publishing another booking notification.
     *
     * @param orderCreationDTO requested appointment and payment method
     * @param idempotencyKey client key shared across retries
     * @return the new or previously completed booking response
     */
    public OrderCreationResponseDTO addOrder(
            OrderCreationDTO orderCreationDTO,
            String idempotencyKey
    ) {
        AuthenticatedUser authenticatedUser = currentUserProvider.getCurrentUser();

        User user = userRepository.findById(authenticatedUser.userId())
                .orElseThrow(UserNotFoundException::new);

        String requestHash = idempotencyRequestHasher.hash(
                "order-creation-v1",
                "idOffer",
                orderCreationDTO.idOffer(),
                "visitDate",
                orderCreationDTO.visitDate(),
                "paymentMethod",
                orderCreationDTO.paymentMethod().name()
        );

        OrderCreationTransactionResult transactionResult = idempotencyRetryExecutor.executeWithCollisionRetry(
                () -> orderCreationTransaction.create(
                        orderCreationDTO,
                        user,
                        idempotencyKey,
                        requestHash
                )
        );
        String checkoutUrl = orderCreationCompletionHandler.complete(transactionResult);
        if (transactionResult.isCompleted()) {
            orderEvents.creationReplayed(transactionResult.orderId());
        }

        return createResponse(
                transactionResult,
                checkoutUrl);

    }

    /**
     * Updates the locked order and publishes its change for cache invalidation after commit.
     *
     * @param request changes and expected order version
     * @param idOrder registered order identifier
     * @return the updated order after flushing its version
     */
    @RetryOnDeadlock
    @Transactional
    public OrderDTO updateOrder(
            OrderUpdatedRequestDTO request,
            Long idOrder
    ) {
        Order order = getRequiredOrderForUpdate(idOrder);
        ReschedulingPolicy.checkVersion(order, request.expectedVersion());
        Payment payment = getRequiredPayment(order);

        orderEvents.trackCalendarChange(order, Kind.UPDATED);
        var previousStart = order.getVisitDate();
        OrderUpdateResult updateResult = orderUpdateCoordinator.prepareUpdate(
                order,
                payment,
                request.idOffer(),
                request.visitDate(),
                request.orderStatus());

        order.setVisitDate(request.visitDate());
        order.setOrderStatus(updateResult.targetStatus());

        Order savedOrder = orderRepository.save(order);

        orderRepository.flush();
        orderEvents.updated(
                savedOrder,
                updateResult.currentStatus(), previousStart);

        return OrderDTOMapper.toDTO(savedOrder);
    }

    /**
     * Deletes a registered customer order with an on-site payment in status {@code NIE_WYMAGANA}.
     * This transaction locks the payment before the order, prepares deletion,
     * removes the entity and publishes the deletion audit event.
     *
     * @param idOrder identifier of the order to delete
     * @throws OrderNotFoundException if the order does not exist
     * @throws MissingPaymentException if the order has no payment
     * @throws OrderDeletionNotAllowedException if the payment method or status prevents deletion
     */
    @RetryOnDeadlock
    @Transactional
    public void deleteOrderById(Long idOrder) {
        Order order = getRequiredOrderForUpdate(idOrder);
        Payment payment = getRequiredPayment(order);

        orderDeletionCoordinator.prepareDeletion(order, payment);

        orderEvents.trackCalendarChange(order, Kind.DELETED);
        orderRepository.delete(order);
        orderEvents.deleted(idOrder);
    }


    /**
     * Cancels a registered customer's appointment and publishes the update in the same transaction.
     * Locks the payment before the order. Any required refund is reserved for submission
     * to Stripe after commit by {@link OrderCancellationService}.
     *
     * @param orderId ID of the registered customer's order to cancel
     * @return reserved refund ID, or {@code null} when no refund is required
     * @throws OrderNotFoundException if the order does not exist
     * @throws MissingPaymentException if the order has no associated payment
     * @throws OrderStatusChangeNotAllowedException if the order or payment state prevents cancellation
     * @see OrderCancellationCoordinator#prepareAdminCancellation
     */
    @RetryOnDeadlock
    @Transactional
    public Long prepareAdminCancellation(Long orderId, long expectedVersion) {
        Order order = getRequiredOrderForUpdate(orderId);
        // Preserve the existing terminal-status error on a repeated cancellation.
        if (order.getOrderStatus() == OrderStatus.NOWE) {
            ReschedulingPolicy.checkVersion(order, expectedVersion);
        }
        Payment payment = getRequiredPayment(order);

        OrderCancellationResult result = orderCancellationCoordinator.prepareAdminCancellation(order, payment);

        orderEvents.trackCalendarChange(order, Kind.CANCELLED);
        order.setOrderStatus(OrderStatus.ANULOWANE);
        orderEvents.updated(order, result.previousStatus());

        return result.refundId();
    }

    private Payment getRequiredPayment(Order order) {
        Payment payment = order.getPayment();

        if (payment == null) {
            throw new MissingPaymentException(
                    "Zamówienie",
                    order.getIdOrder()
            );
        }

        return payment;
    }

    private OrderCreationResponseDTO createResponse(
            OrderCreationTransactionResult transactionResult,
            String checkoutUrl
    ) {
        return new OrderCreationResponseDTO(
                transactionResult.orderId(),
                transactionResult.checkoutRequest().paymentMethod(),
                transactionResult.checkoutRequest().paymentStatus(),
                checkoutUrl
        );
    }

    private Order getRequiredOrderForUpdate(Long orderId) {
        paymentRepository.findForUpdateByOrder_IdOrder(orderId);
        return orderRepository.findForUpdateByIdOrder(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }
}
