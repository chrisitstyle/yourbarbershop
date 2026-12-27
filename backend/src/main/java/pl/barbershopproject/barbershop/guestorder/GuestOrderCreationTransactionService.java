package pl.barbershopproject.barbershop.guestorder;

import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderCreationDTOMapper;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestResult;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferQuery;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentCreator;

import java.time.Clock;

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
    private final Clock clock;

    @Override
    // resolves idempotency and persists the guest order, slot and payment atomically.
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentCreationResult bookForAdmin(GuestOrderCreationDTO request, String actorEmail, boolean sendConfirmation) {
        return persist(request, actorEmail, sendConfirmation).payment();
    }

    private record Booking(GuestOrder order, PaymentCreationResult payment) {}

    private Booking persist(GuestOrderCreationDTO guestOrderCreationDTO, String actorEmail, boolean sendConfirmation) {
        Offer offer = actorEmail == null ? offerQuery.getRequiredOffer(guestOrderCreationDTO.idOffer())
                : offerQuery.getOfferForAdminBooking(guestOrderCreationDTO.idOffer());

        GuestOrder guestOrder = GuestOrderCreationDTOMapper.toEntity(
                guestOrderCreationDTO,
                offer,
                clock
        );

        GuestOrder savedGuestOrder = guestOrderRepository.save(guestOrder);
        if (actorEmail == null) appointmentReservation.reserveSlot(savedGuestOrder);
        else appointmentReservation.reserveAdminSlot(savedGuestOrder);

        PaymentCreationResult paymentCreationResult = paymentCreator.createForGuestOrder(
                        savedGuestOrder,
                        guestOrderCreationDTO.paymentMethod());

        if (actorEmail == null) guestOrderEvents.created(savedGuestOrder, paymentCreationResult.payment());
        else guestOrderEvents.createdByAdmin(savedGuestOrder, paymentCreationResult.payment(), actorEmail, sendConfirmation);
        return new Booking(savedGuestOrder, paymentCreationResult);
    }
}
