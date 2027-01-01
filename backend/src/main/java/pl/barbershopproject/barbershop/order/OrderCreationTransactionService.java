package pl.barbershopproject.barbershop.order;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.event.OrderEvents;
import pl.barbershopproject.barbershop.order.mapper.OrderCreationDTOMapper;
import pl.barbershopproject.barbershop.ordercreation.BookingChannel;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;
import pl.barbershopproject.barbershop.user.User;

/** Persists registered customer bookings and publishes creation events in the same transaction. */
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
    private final PaymentDeadlinePolicy paymentDeadlinePolicy;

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
                idempotencyKey, requestHash, user.getIdUser()
        );

        return switch (idempotencyResult.resolution()) {
            case NEW -> createNewOrder(idempotencyResult.requestId(), orderCreationDTO, user);
            case IN_PROGRESS -> OrderCreationTransactionResult.inProgress(idempotencyResult.requestId());
            case RESOURCE_CREATED -> OrderCreationTransactionResult.resourceCreated(
                    idempotencyResult.requestId(),
                    idempotencyResult.resourceId(),
                    idempotencyResult.checkoutRequest()
            );
            case COMPLETED -> OrderCreationTransactionResult.completed(
                    idempotencyResult.requestId(),
                    idempotencyResult.resourceId(),
                    idempotencyResult.checkoutRequest(),
                    idempotencyResult.checkoutUrl()
            );
        };
    }

    private OrderCreationTransactionResult createNewOrder(
            Long idempotencyRequestId,
            OrderCreationDTO request,
            User user
    ) {
        BookingResult booking = persist(request, user, BookingChannel.CUSTOMER);
        orderEvents.created(booking.order(), booking.paymentResult().payment());

        Long orderId = booking.order().getIdOrder();
        PaymentCheckoutRequest checkoutRequest = booking.paymentResult().checkoutRequest();
        idempotencyRequestManager.markResourceCreated(idempotencyRequestId, orderId, checkoutRequest);

        return OrderCreationTransactionResult.resourceCreated(idempotencyRequestId, orderId, checkoutRequest);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentCreationResult bookForAdmin(
            OrderCreationDTO request,
            User customer,
            String actorEmail,
            boolean sendConfirmation
    ) {
        BookingResult booking = persist(request, customer, BookingChannel.ADMIN);
        orderEvents.createdByAdmin(
                booking.order(), booking.paymentResult().payment(), actorEmail, sendConfirmation
        );

        return booking.paymentResult();
    }

    /**
     * Checks the full checkout window and the start before persistence. Replays bypass this path
     * so a retry never resets the deadline, requires a second full payment window or fails
     * because the visit has already started.
     */
    private BookingResult persist(OrderCreationDTO request, User customer, BookingChannel channel) {
        BookingWindow bookingWindow = bookingPolicy.currentWindow();
        bookingWindow.validateBookingDate(request.visitDate().toLocalDate());
        PaymentCreationContext paymentContext = paymentDeadlinePolicy.preparePayment(
                request.paymentMethod(), request.visitDate()
        );

        Offer offer = switch (channel) {
            case CUSTOMER -> offerQuery.getRequiredOffer(request.idOffer());
            case ADMIN -> offerQuery.getOfferForAdminBooking(request.idOffer());
        };

        // Checked after the offer lookup, so a missing offer is still reported first.
        bookingWindow.validateFutureStart(request.visitDate());
        Order order = OrderCreationDTOMapper.toEntity(request, customer, offer, bookingWindow.now());
        Order savedOrder = orderRepository.save(order);

        switch (channel) {
            case CUSTOMER -> appointmentReservation.reserveSlot(savedOrder, bookingWindow);
            case ADMIN -> appointmentReservation.reserveAdminSlot(savedOrder, bookingWindow);
        }

        PaymentCreationResult paymentResult = paymentCreator.createForOrder(savedOrder, paymentContext);
        return new BookingResult(savedOrder, paymentResult);
    }

    private record BookingResult(Order order, PaymentCreationResult paymentResult) {
    }
}
