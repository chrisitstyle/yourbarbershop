package pl.barbershopproject.barbershop.order.mapper;

import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.UserInOrderDTO;
import pl.barbershopproject.barbershop.payment.Payment;

/** Maps a registered order with its optional customer summary and booked service snapshot. */
public final class OrderDTOMapper {

    private OrderDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Keeps the booked service details even when the catalogue entry is gone.
     *
     * @param order registered order with a booking snapshot
     * @return order details with {@code user} set to {@code null} when the customer is missing.
     *         The offer ID and payment fields reflect their respective links independently.
     */
    public static OrderDTO toDTO(Order order) {
        UserInOrderDTO customer = UserInOrderDTOMapper.toDTO(order.getUser());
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
