package pl.barbershopproject.barbershop.order;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;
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
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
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

import java.util.List;

@Service
@RequiredArgsConstructor
class OrderService {

    private final CurrentUserProvider currentUserProvider;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final AppointmentReservation appointmentReservation;
    private final OrderEvents orderEvents;
    private final OrderCreationTransaction orderCreationTransaction;
    private final IdempotencyRequestHasher idempotencyRequestHasher;
    private final OrderUpdateCoordinator orderUpdateCoordinator;
    private final OrderCreationCompletionHandler orderCreationCompletionHandler;
    private final OrderModificationPolicy orderModificationPolicy;
    private final OrderCancellationCoordinator orderCancellationCoordinator;

    @CacheEvict(value = "orders", allEntries = true)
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

        OrderCreationTransactionResult transactionResult = createOrderTransaction(
                orderCreationDTO,
                user,
                idempotencyKey,
                requestHash
        );
        String checkoutUrl = orderCreationCompletionHandler.complete(transactionResult);

        return createResponse(
                transactionResult,
                checkoutUrl);

    }

    @Cacheable(value = "orders", key = "'all'")
    public List<OrderDTO> getAllOrders() {
        return orderRepository.findAll().stream()
                .map(OrderDTOMapper::toDTO)
                .toList();
    }

    @Cacheable(value = "orders", key = "#idOrder")
    public OrderDTO getSingleOrder(Long idOrder) {
        return OrderDTOMapper.toDTO(
                getRequiredOrder(idOrder)
        );
    }

    @Cacheable(
            value = "orders",
            key = "'status_' + #orderStatus.toUpperCase()"
    )
    public List<OrderDTO> getOrdersByStatus(String orderStatus) {
        OrderStatus parsedOrderStatus =
                parseOrderStatus(orderStatus);

        return orderRepository
                .findOrdersByStatus(parsedOrderStatus)
                .stream()
                .map(OrderDTOMapper::toDTO)
                .toList();
    }

    @Transactional
    @CacheEvict(value = "orders", allEntries = true)
    public OrderDTO updateOrder(
            OrderUpdatedRequestDTO request,
            Long idOrder
    ) {
        Order order = getRequiredOrderForUpdate(idOrder);
        Payment payment = getRequiredPayment(order);

        OrderUpdateResult updateResult = orderUpdateCoordinator.prepareUpdate(
                order,
                payment,
                request.idOffer(),
                request.visitDate(),
                request.orderStatus());

        order.setVisitDate(request.visitDate());
        order.setOrderStatus(updateResult.targetStatus());

        Order savedOrder = orderRepository.save(order);

        orderEvents.updated(
                savedOrder,
                updateResult.currentStatus());

        return OrderDTOMapper.toDTO(savedOrder);
    }

    @Transactional
    @CacheEvict(value = "orders", allEntries = true)
    public void deleteOrderById(Long idOrder) {
        Order order = getRequiredOrderForUpdate(idOrder);
        Payment payment = getRequiredPayment(order);

        orderModificationPolicy.validateDeletion(payment);

        appointmentReservation.releaseIfReserved(
                order.getVisitDate(),
                order.getOrderStatus());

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
    @Transactional
    @CacheEvict(value = "orders", allEntries = true)
    public Long prepareAdminCancellation(Long orderId) {
        Order order = getRequiredOrderForUpdate(orderId);
        Payment payment = getRequiredPayment(order);

        OrderCancellationResult result = orderCancellationCoordinator.prepareAdminCancellation(order, payment);

        order.setOrderStatus(OrderStatus.ANULOWANE);
        orderEvents.updated(order, result.previousStatus());

        return result.refundId();
    }



    private Order getRequiredOrder(Long idOrder) {
        return orderRepository.findById(idOrder)
                .orElseThrow(() -> new OrderNotFoundException(idOrder));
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

    private OrderStatus parseOrderStatus(String orderStatus) {
        try {
            return OrderStatus.valueOf(
                    orderStatus.toUpperCase()
            );
        } catch (IllegalArgumentException _) {
            throw new InvalidOrderStatusException();
        }
    }

    private OrderCreationTransactionResult createOrderTransaction(
            OrderCreationDTO orderCreationDTO,
            User user,
            String idempotencyKey,
            String requestHash
    ) {
        try {
            return orderCreationTransaction.create(
                    orderCreationDTO,
                    user,
                    idempotencyKey,
                    requestHash
            );
        } catch (IdempotencyRequestCollisionException _) {
            try {
                return orderCreationTransaction.create(
                        orderCreationDTO,
                        user,
                        idempotencyKey,
                        requestHash
                );
            } catch (IdempotencyRequestCollisionException _) {
                throw IdempotencyConflictException.alreadyProcessing();
            }
        }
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
