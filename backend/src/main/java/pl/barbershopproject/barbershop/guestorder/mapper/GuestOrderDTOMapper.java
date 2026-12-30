package pl.barbershopproject.barbershop.guestorder.mapper;

import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.payment.Payment;

/** Maps a guest booking using the contact details stored on the order. */
public final class GuestOrderDTOMapper {

    private GuestOrderDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Keeps the booked service details even when the catalogue entry is gone.
     *
     * @param guestOrder guest order with an optional contact email and a booking snapshot
     * @return order details with a nullable offer ID and null payment fields if no payment exists
     */
    public static GuestOrderDTO toDTO(GuestOrder guestOrder) {
        Payment payment = guestOrder.getPayment();
        BookedOfferDTO bookedOffer = BookedOfferDTO.from(guestOrder.getOffer(), guestOrder.getBookedOffer());

        return new GuestOrderDTO(
                guestOrder.getIdGuestOrder(),
                guestOrder.getFirstname(),
                guestOrder.getLastname(),
                guestOrder.getPhonenumber(),
                guestOrder.getEmail(),
                bookedOffer,
                guestOrder.getOrderDate(),
                guestOrder.getVisitDate(),
                guestOrder.getOrderStatus(),
                payment == null ? null : payment.getPaymentMethod(),
                payment == null ? null : payment.getPaymentStatus(),
                guestOrder.getVersion()
        );
    }
}
