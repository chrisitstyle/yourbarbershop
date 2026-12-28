package pl.barbershopproject.barbershop.order.mapper;

import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.Objects;

public final class OrderCreationDTOMapper {

    private OrderCreationDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param dto requested visit
     * @param user registered customer
     * @param offer source of the immutable booking snapshot
     * @param orderDate salon-local time captured when validating the booking horizon
     * @return an unsaved order with the original requested start
     * @throws NullPointerException if a required argument is missing
     */
    public static Order toEntity(
            OrderCreationDTO dto,
            User user,
            Offer offer,
            LocalDateTime orderDate
    ) {
        Objects.requireNonNull(dto, "Dane zamówienia nie mogą być null");

        Objects.requireNonNull(user, "Użytkownik nie może być null");

        Objects.requireNonNull(offer, "Oferta nie może być null");

        Objects.requireNonNull(orderDate, "Data zamówienia nie może być null");

        return Order.builder()
                .user(user)
                .offer(offer)
                .bookedOffer(BookedOffer.from(offer))
                .orderDate(orderDate)
                .visitDate(dto.visitDate())
                .orderStatus(OrderStatus.NOWE)
                .build();
    }
}
