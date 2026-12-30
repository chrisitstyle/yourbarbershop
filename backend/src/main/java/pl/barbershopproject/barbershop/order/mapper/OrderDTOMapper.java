package pl.barbershopproject.barbershop.order.mapper;

import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.UserInOrderDTO;
import pl.barbershopproject.barbershop.payment.Payment;

/** Maps a registered order with a customer summary and the booked service snapshot. */
public final class OrderDTOMapper {

    private OrderDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Keeps the booked service details even when the catalogue entry is gone.
     *
     * @param order order with a linked customer and a booking snapshot
     * @return order details with a nullable offer ID and null payment fields if no payment exists
     * @throws NullPointerException if the order has no linked customer
     */
    public static OrderDTO toDTO(Order order) {
        UserInOrderDTO customer = UserInOrderDTOMapper.toUserInOrderDTO(order.getUser());
        Payment payment = order.getPayment();
        BookedOfferDTO bookedOffer = BookedOfferDTO.from(order.getOffer(), order.getBookedOffer());

        return new OrderDTO(
                order.getIdOrder(),
                customer,
                bookedOffer,
                order.getOrderDate(),
                order.getVisitDate(),
                order.getOrderStatus(),
                payment == null ? null : payment.getPaymentMethod(),
                payment == null ? null : payment.getPaymentStatus(),
                order.getVersion()
        );
    }
}
