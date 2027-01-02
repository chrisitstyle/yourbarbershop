package pl.barbershopproject.barbershop.guestorder;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent.Kind;
import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationResponseDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderDTOMapper;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationCoordinator;
import pl.barbershopproject.barbershop.order.cancellation.OrderCancellationResult;
import pl.barbershopproject.barbershop.order.deletion.OrderDeletionCoordinator;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.order.exception.MissingPaymentException;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.update.OrderUpdateCoordinator;
import pl.barbershopproject.barbershop.ordercreation.OrderCreationCompletionHandler;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateResult;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;

@Service
@RequiredArgsConstructor
public class GuestOrderService {

    private final GuestOrderRepository guestOrderRepository;
    private final PaymentRepository paymentRepository;
    private final GuestOrderEvents guestOrderEvents;
    private final OrderUpdateCoordinator orderUpdateCoordinator;
    private final GuestOrderCreationTransaction guestOrderCreationTransaction;
    private final IdempotencyRequestHasher idempotencyRequestHasher;
    private final IdempotencyRetryExecutor idempotencyRetryExecutor;
    private final OrderCreationCompletionHandler orderCreationCompletionHandler;
    private final OrderDeletionCoordinator orderDeletionCoordinator;
    private final OrderCancellationCoordinator orderCancellationCoordinator;

    @CacheEvict(value = "guestOrders", allEntries = true)
    public GuestOrderCreationResponseDTO addGuestOrder(
            GuestOrderCreationDTO guestOrderCreationDTO,
            String idempotencyKey
    ) {
        String requestHash = idempotencyRequestHasher.hash(
                "guest-order-creation-v1",
                "firstname",
                guestOrderCreationDTO.firstname(),
                "lastname",
                guestOrderCreationDTO.lastname(),
                "phonenumber",
                guestOrderCreationDTO.phonenumber(),
                "email",
                guestOrderCreationDTO.email(),
                "idOffer",
                guestOrderCreationDTO.idOffer(),
                "visitDate",
                guestOrderCreationDTO.visitDate(),
                "paymentMethod",
                guestOrderCreationDTO.paymentMethod().name()
        );

        GuestOrderCreationTransactionResult transactionResult = idempotencyRetryExecutor.executeWithCollisionRetry(
                () -> guestOrderCreationTransaction.create(
                        guestOrderCreationDTO,
                        idempotencyKey,
                        requestHash
                )
        );

        String checkoutUrl = orderCreationCompletionHandler.complete(transactionResult);

        return createResponse(transactionResult, checkoutUrl);
    }

    public List<GuestOrderDTO> getAllGuestOrders() {
        return guestOrderRepository.findAll().stream()
                .map(GuestOrderDTOMapper::toDTO)
                .toList();
    }

    public GuestOrderDTO getGuestOrder(Long idGuestOrder) {
        return GuestOrderDTOMapper.toDTO(
                getRequiredGuestOrder(idGuestOrder));
    }

    public List<GuestOrderDTO> getGuestOrdersByStatus(
            OrderStatus orderStatus) {
        return guestOrderRepository
                .findGuestOrdersByStatus(orderStatus)
                .stream()
                .map(GuestOrderDTOMapper::toDTO)
                .toList();
    }

    @RetryOnDeadlock
    @Transactional
    public GuestOrderDTO updateGuestOrder(
            GuestOrderUpdateRequestDTO request,
            Long idGuestOrder
    ) {
        GuestOrder guestOrder = getRequiredGuestOrderForUpdate(idGuestOrder);
        ReschedulingPolicy.checkVersion(guestOrder, request.expectedVersion());

        Payment payment = getRequiredPayment(guestOrder);

        guestOrderEvents.trackCalendarChange(guestOrder, Kind.UPDATED);
        var previousStart = guestOrder.getVisitDate();
        OrderUpdateResult updateResult = orderUpdateCoordinator.prepareUpdate(
                guestOrder,
                payment,
                request.idOffer(),
                request.visitDate(),
                request.orderStatus());

        applyUpdate(
                guestOrder,
                request,
                updateResult.targetStatus());

        GuestOrder savedGuestOrder = guestOrderRepository.save(guestOrder);

        guestOrderRepository.flush();
        guestOrderEvents.updated(savedGuestOrder, updateResult.currentStatus(), previousStart);

        return GuestOrderDTOMapper.toDTO(savedGuestOrder);
    }

    /**
     * Deletes a guest order with an on-site payment in status {@code NIE_WYMAGANA}.
     * This transaction locks the payment before the order, prepares deletion,
     * removes the entity and publishes the deletion audit event.
     *
     * @param idGuestOrder identifier of the order to delete
     * @throws GuestOrderNotFoundException if the order does not exist
     * @throws MissingPaymentException if the order has no payment
     * @throws OrderDeletionNotAllowedException if the payment method or status prevents deletion
     */
    @RetryOnDeadlock
    @Transactional
    public void deleteGuestOrderById(Long idGuestOrder) {
        GuestOrder guestOrder = getRequiredGuestOrderForUpdate(idGuestOrder);
        Payment payment = getRequiredPayment(guestOrder);

        orderDeletionCoordinator.prepareDeletion(guestOrder, payment);

        guestOrderEvents.trackCalendarChange(guestOrder, Kind.DELETED);
        guestOrderRepository.delete(guestOrder);
        guestOrderEvents.deleted(idGuestOrder);
    }


    /**
     * Cancels a guest appointment and publishes the update in the same transaction.
     * Locks the payment before the order. Any required refund is reserved for submission
     * to Stripe after commit by {@link pl.barbershopproject.barbershop.order.OrderCancellationService}.
     *
     * @param guestOrderId ID of the guest order to cancel
     * @return reserved refund ID, or {@code null} when no refund is required
     * @throws GuestOrderNotFoundException if the order does not exist
     * @throws MissingPaymentException if the order has no associated payment
     * @throws OrderStatusChangeNotAllowedException if the order or payment state prevents cancellation
     * @see OrderCancellationCoordinator#prepareAdminCancellation
     */
    @RetryOnDeadlock
    @Transactional
    public Long prepareAdminCancellation(Long guestOrderId, long expectedVersion) {
        GuestOrder guestOrder = getRequiredGuestOrderForUpdate(guestOrderId);
        // Preserve the existing terminal-status error on a repeated cancellation.
        if (guestOrder.getOrderStatus() == OrderStatus.NOWE) {
            ReschedulingPolicy.checkVersion(guestOrder, expectedVersion);
        }
        Payment payment = getRequiredPayment(guestOrder);

        OrderCancellationResult result = orderCancellationCoordinator.prepareAdminCancellation(guestOrder, payment);

        guestOrderEvents.trackCalendarChange(guestOrder, Kind.CANCELLED);
        guestOrder.setOrderStatus(OrderStatus.ANULOWANE);
        guestOrderEvents.updated(guestOrder, result.previousStatus());

        return result.refundId();
    }


    private GuestOrderCreationResponseDTO createResponse(
            GuestOrderCreationTransactionResult transactionResult,
            String checkoutUrl
    ) {
        return new GuestOrderCreationResponseDTO(
                transactionResult.guestOrderId(),
                transactionResult.checkoutRequest().paymentMethod(),
                transactionResult.checkoutRequest().paymentStatus(),
                checkoutUrl
        );
    }

    private GuestOrder getRequiredGuestOrder(
            Long idGuestOrder
    ) {
        return guestOrderRepository.findById(idGuestOrder)
                .orElseThrow(() -> new GuestOrderNotFoundException(idGuestOrder));
    }

    private Payment getRequiredPayment(
            GuestOrder guestOrder
    ) {
        Payment payment = guestOrder.getPayment();

        if (payment == null) {
            throw new MissingPaymentException(
                    "Zamówienie gościa",
                    guestOrder.getIdGuestOrder()
            );
        }

        return payment;
    }

    private void applyUpdate(
            GuestOrder guestOrder,
            GuestOrderUpdateRequestDTO request,
            OrderStatus targetOrderStatus
    ) {
        guestOrder.setFirstname(request.firstname());
        guestOrder.setLastname(request.lastname());
        guestOrder.setPhonenumber(request.phonenumber());
        if ((request.email() == null || request.email().isBlank()) && guestOrder.getEmail() != null) {
            throw new InvalidOrderUpdateException("The existing guest email cannot be removed");
        }
        guestOrder.setEmail(request.email() == null || request.email().isBlank() ? null : request.email());
        guestOrder.setVisitDate(request.visitDate());
        guestOrder.setOrderStatus(targetOrderStatus);
    }

    private GuestOrder getRequiredGuestOrderForUpdate(Long guestOrderId) {
        paymentRepository.findForUpdateByGuestOrder_IdGuestOrder(guestOrderId);
        return guestOrderRepository
                .findForUpdateByIdGuestOrder(guestOrderId)
                .orElseThrow(() -> new GuestOrderNotFoundException(guestOrderId));
    }
}
