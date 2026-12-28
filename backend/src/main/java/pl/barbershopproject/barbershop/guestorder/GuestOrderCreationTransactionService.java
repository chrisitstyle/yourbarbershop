package pl.barbershopproject.barbershop.guestorder;

import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderCreationDTOMapper;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;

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

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException if a new visit exceeds the salon's booking horizon
     */
    @Override
    @RetryOnDeadlock
    @Transactional
    public GuestOrderCreationTransactionResult create(
            GuestOrderCreationDTO guestOrderCreationDTO,
            String idempotencyKey,
            String requestHash
    ) {
        IdempotencyRequestResult idempotencyResult = idempotencyRequestManager.startGuestOrderCreation(
                        idempotencyKey,
                        requestHash);

        return switch (idempotencyResult.resolution()) {
            case NEW -> createNewGuestOrder(
                    idempotencyResult.requestId(),
                    guestOrderCreationDTO
            );

            case IN_PROGRESS -> GuestOrderCreationTransactionResult.inProgress(
                            idempotencyResult.requestId());

            case RESOURCE_CREATED -> GuestOrderCreationTransactionResult.resourceCreated(
                            idempotencyResult.requestId(),
                            idempotencyResult.resourceId(),
                            idempotencyResult.checkoutRequest());

            case COMPLETED -> GuestOrderCreationTransactionResult.completed(
                            idempotencyResult.requestId(),
                            idempotencyResult.resourceId(),
                            idempotencyResult.checkoutRequest(),
                            idempotencyResult.checkoutUrl());
        };
    }

    private GuestOrderCreationTransactionResult createNewGuestOrder(
            Long idempotencyRequestId,
            GuestOrderCreationDTO guestOrderCreationDTO
    ) {
        var booking = persist(guestOrderCreationDTO, null, true);
        idempotencyRequestManager.markResourceCreated(idempotencyRequestId,
                booking.order().getIdGuestOrder(), booking.payment().checkoutRequest());
        return GuestOrderCreationTransactionResult.resourceCreated(idempotencyRequestId,
                booking.order().getIdGuestOrder(), booking.payment().checkoutRequest());
    }

    /**
     * Books a new administrator visit within the same inclusive horizon as a public booking.
     * @param request service, local start and payment method and guest contact information
     * @param actorEmail administrator responsible for the booking
     * @param sendConfirmation whether to request confirmation after commit
     * @return the payment created in the caller's transaction
     * @throws IllegalArgumentException if the start exceeds the end of next year in salon time
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentCreationResult bookForAdmin(GuestOrderCreationDTO request, String actorEmail, boolean sendConfirmation) {
        return persist(request, actorEmail, sendConfirmation).payment();
    }

    private record Booking(GuestOrder order, PaymentCreationResult payment) {}

    private Booking persist(GuestOrderCreationDTO guestOrderCreationDTO, String actorEmail, boolean sendConfirmation) {
        // Only new bookings reach this point. Completed idempotent requests replay without revalidation.
        var window = bookingPolicy.currentWindow();
        window.validateBookingDate(guestOrderCreationDTO.visitDate().toLocalDate());
        Offer offer = actorEmail == null ? offerQuery.getRequiredOffer(guestOrderCreationDTO.idOffer())
                : offerQuery.getOfferForAdminBooking(guestOrderCreationDTO.idOffer());

        GuestOrder guestOrder = GuestOrderCreationDTOMapper.toEntity(
                guestOrderCreationDTO,
                offer,
                window.now()
        );

        GuestOrder savedGuestOrder = guestOrderRepository.save(guestOrder);
        if (actorEmail == null) appointmentReservation.reserveSlot(savedGuestOrder, window);
        else appointmentReservation.reserveAdminSlot(savedGuestOrder, window);

        PaymentCreationResult paymentCreationResult = paymentCreator.createForGuestOrder(
                        savedGuestOrder,
                        guestOrderCreationDTO.paymentMethod());

        if (actorEmail == null) guestOrderEvents.created(savedGuestOrder, paymentCreationResult.payment());
        else guestOrderEvents.createdByAdmin(savedGuestOrder, paymentCreationResult.payment(), actorEmail, sendConfirmation);
        return new Booking(savedGuestOrder, paymentCreationResult);
    }
}
