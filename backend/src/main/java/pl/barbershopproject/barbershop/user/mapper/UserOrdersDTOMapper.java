package pl.barbershopproject.barbershop.user.mapper;

import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.user.dto.UserOrdersDTO;

/** Maps a single history entry without traversing back to the customer. */
public final class UserOrdersDTOMapper {

    private UserOrdersDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Keeps the booked service details even when the catalogue entry is gone.
     *
     * @param order order from the customer profile with its booking snapshot
     * @return history entry with a nullable offer ID and null payment fields if no payment exists
     */
    public static UserOrdersDTO toOrdersInUserDTO(Order order) {
        Payment payment = order.getPayment();
        BookedOfferDTO bookedOffer = BookedOfferDTO.from(order.getOffer(), order.getBookedOffer());

        return new UserOrdersDTO(
                order.getIdOrder(),
                bookedOffer,
                order.getOrderDate(),
                order.getVisitDate(),
                order.getOrderStatus(),
                payment == null ? null : payment.getPaymentMethod(),
                payment == null ? null : payment.getPaymentStatus()
        );
    }
}
