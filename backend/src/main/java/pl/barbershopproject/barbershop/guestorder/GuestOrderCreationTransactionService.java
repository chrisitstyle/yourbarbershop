package pl.barbershopproject.barbershop.guestorder;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderCreationDTOMapper;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.ordercreation.BookingChannel;
import pl.barbershopproject.barbershop.payment.PaymentCheckoutRequest;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;

/** Persists guest bookings and publishes creation events in the same transaction. */
@Service
@RequiredArgsConstructor
class GuestOrderCreationTransactionService
        implements GuestOrderCreationTransaction {

    private final GuestOrderRepository guestOrderRepository;
    private final OfferQuery offerQuery;
    private final AppointmentReservation appointmentReservation;
    private final PaymentCreator paymentCreator;
    private final GuestOrderEvents guestOrderEvents;
    private final IdempotencyRequestManager idempotencyRequestManager;
    private final AppointmentBookingPolicy bookingPolicy;
    private final PaymentDeadlinePolicy paymentDeadlinePolicy;

    @Override
    @RetryOnDeadlock
    @Transactional
    public GuestOrderCreationTransactionResult create(
            GuestOrderCreationDTO guestOrderCreationDTO,
            String idempotencyKey,
            String requestHash
    ) {
        IdempotencyRequestResult idempotencyResult = idempotencyRequestManager.startGuestOrderCreation(
                idempotencyKey, requestHash
        );

        return switch (idempotencyResult.resolution()) {
            case NEW -> createNewGuestOrder(idempotencyResult.requestId(), guestOrderCreationDTO);
            case IN_PROGRESS -> GuestOrderCreationTransactionResult.inProgress(idempotencyResult.requestId());
            case RESOURCE_CREATED -> GuestOrderCreationTransactionResult.resourceCreated(
                    idempotencyResult.requestId(),
                    idempotencyResult.resourceId(),
                    idempotencyResult.checkoutRequest()
            );
            case COMPLETED -> GuestOrderCreationTransactionResult.completed(
                    idempotencyResult.requestId(),
                    idempotencyResult.resourceId(),
                    idempotencyResult.checkoutRequest(),
                    idempotencyResult.checkoutUrl()
            );
        };
    }

    private GuestOrderCreationTransactionResult createNewGuestOrder(
            Long idempotencyRequestId,
            GuestOrderCreationDTO request
    ) {
        BookingResult booking = persist(request, BookingChannel.CUSTOMER);
        guestOrderEvents.created(booking.order(), booking.paymentResult().payment());

        Long orderId = booking.order().getIdGuestOrder();
        PaymentCheckoutRequest checkoutRequest = booking.paymentResult().checkoutRequest();
        idempotencyRequestManager.markResourceCreated(idempotencyRequestId, orderId, checkoutRequest);

        return GuestOrderCreationTransactionResult.resourceCreated(idempotencyRequestId, orderId, checkoutRequest);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentCreationResult bookForAdmin(
            GuestOrderCreationDTO request,
            String actorEmail,
            boolean sendConfirmation
    ) {
        BookingResult booking = persist(request, BookingChannel.ADMIN);
        guestOrderEvents.createdByAdmin(
                booking.order(), booking.paymentResult().payment(), actorEmail, sendConfirmation
        );

        return booking.paymentResult();
    }

    /**
     * Checks the full checkout window and the start before persistence. Replays bypass this path
     * so a retry never resets the deadline, requires a second full payment window or fails
     * because the visit has already started.
     */
    private BookingResult persist(GuestOrderCreationDTO request, BookingChannel channel) {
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
        GuestOrder order = GuestOrderCreationDTOMapper.toEntity(request, offer, bookingWindow.now());
        GuestOrder savedOrder = guestOrderRepository.save(order);

        switch (channel) {
            case CUSTOMER -> appointmentReservation.reserveSlot(savedOrder, bookingWindow);
            case ADMIN -> appointmentReservation.reserveAdminSlot(savedOrder, bookingWindow);
        }

        PaymentCreationResult paymentResult = paymentCreator.createForGuestOrder(savedOrder, paymentContext);
        return new BookingResult(savedOrder, paymentResult);
    }

    private record BookingResult(GuestOrder order, PaymentCreationResult paymentResult) {
    }
}
