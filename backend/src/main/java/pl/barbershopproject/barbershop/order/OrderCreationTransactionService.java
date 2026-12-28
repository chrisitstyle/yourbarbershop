package pl.barbershopproject.barbershop.order;

import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.order.mapper.OrderCreationDTOMapper;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;
import pl.barbershopproject.barbershop.user.User;

@Service
@RequiredArgsConstructor
class OrderCreationTransactionService implements OrderCreationTransaction {

    private final OrderRepository orderRepository;
    private final OfferQuery offerQuery;
    private final AppointmentReservation appointmentReservation;
    private final PaymentCreator paymentCreator;
    private final OrderEvents orderEvents;
    private final IdempotencyRequestManager idempotencyRequestManager;
    private final AppointmentBookingPolicy bookingPolicy;

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException if a new visit exceeds the salon's booking horizon
     */
    @Override
    @RetryOnDeadlock
    @Transactional
    public OrderCreationTransactionResult create(
            OrderCreationDTO orderCreationDTO,
            User user,
            String idempotencyKey,
            String requestHash
    ) {
        IdempotencyRequestResult idempotencyResult = idempotencyRequestManager.startOrderCreation(
                        idempotencyKey,
                        requestHash,
                        user.getIdUser()
                );

        return switch (idempotencyResult.resolution()) {
            case NEW -> createNewOrder(
                    idempotencyResult.requestId(),
                    orderCreationDTO,
                    user
            );

            case IN_PROGRESS ->
                    OrderCreationTransactionResult.inProgress(
                            idempotencyResult.requestId()
                    );

            case RESOURCE_CREATED ->
                    OrderCreationTransactionResult.resourceCreated(
                            idempotencyResult.requestId(),
                            idempotencyResult.resourceId(),
                            idempotencyResult.checkoutRequest()
                    );

            case COMPLETED ->
                    OrderCreationTransactionResult.completed(
                            idempotencyResult.requestId(),
                            idempotencyResult.resourceId(),
                            idempotencyResult.checkoutRequest(),
                            idempotencyResult.checkoutUrl()
                    );
        };
    }

    private OrderCreationTransactionResult createNewOrder(
            Long idempotencyRequestId,
            OrderCreationDTO orderCreationDTO,
            User user
    ) {
        var booking = persist(orderCreationDTO, user, null, true);
        idempotencyRequestManager.markResourceCreated(idempotencyRequestId,
                booking.order().getIdOrder(), booking.payment().checkoutRequest());
        return OrderCreationTransactionResult.resourceCreated(idempotencyRequestId,
                booking.order().getIdOrder(), booking.payment().checkoutRequest());
    }

    /**
     * Books a new administrator visit within the same inclusive horizon as a public booking.
     * @param request service, local start and payment method
     * @param customer registered customer
     * @param actorEmail administrator responsible for the booking
     * @param sendConfirmation whether to request confirmation after commit
     * @return the payment created in the caller's transaction
     * @throws IllegalArgumentException if the start exceeds the end of next year in salon time
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentCreationResult bookForAdmin(OrderCreationDTO request, User customer, String actorEmail,
                                              boolean sendConfirmation) {
        return persist(request, customer, actorEmail, sendConfirmation).payment();
    }

    private record Booking(Order order, PaymentCreationResult payment) {}

    private Booking persist(OrderCreationDTO orderCreationDTO, User user, String actorEmail, boolean sendConfirmation) {
        // Only new bookings reach this point. Completed idempotent requests replay without revalidation.
        var window = bookingPolicy.currentWindow();
        window.validateBookingDate(orderCreationDTO.visitDate().toLocalDate());
        Offer offer = actorEmail == null ? offerQuery.getRequiredOffer(orderCreationDTO.idOffer())
                : offerQuery.getOfferForAdminBooking(orderCreationDTO.idOffer());

        Order order = OrderCreationDTOMapper.toEntity(
                orderCreationDTO,
                user,
                offer,
                window.now()
        );

        Order savedOrder = orderRepository.save(order);
        if (actorEmail == null) appointmentReservation.reserveSlot(savedOrder, window);
        else appointmentReservation.reserveAdminSlot(savedOrder, window);

        PaymentCreationResult paymentCreationResult =
                paymentCreator.createForOrder(
                        savedOrder,
                        orderCreationDTO.paymentMethod()
                );

        if (actorEmail == null) orderEvents.created(savedOrder, paymentCreationResult.payment());
        else orderEvents.createdByAdmin(savedOrder, paymentCreationResult.payment(), actorEmail, sendConfirmation);
        return new Booking(savedOrder, paymentCreationResult);
    }
}
