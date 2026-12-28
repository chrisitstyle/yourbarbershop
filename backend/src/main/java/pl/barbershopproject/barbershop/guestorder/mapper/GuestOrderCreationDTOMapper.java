package pl.barbershopproject.barbershop.guestorder.mapper;

import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.Objects;

public final class GuestOrderCreationDTOMapper {

    private GuestOrderCreationDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param dto requested visit and guest contact information
     * @param offer source of the immutable booking snapshot
     * @param orderDate salon-local time captured when validating the booking horizon
     * @return an unsaved order with the original requested start
     * @throws NullPointerException if a required argument is missing
     */
    public static GuestOrder toEntity(
            GuestOrderCreationDTO dto,
            Offer offer,
            LocalDateTime orderDate
    ) {
        Objects.requireNonNull(dto, "Dane zamówienia gościa nie mogą być null");

        Objects.requireNonNull(offer, "Oferta nie może być null");

        Objects.requireNonNull(orderDate, "Data zamówienia nie może być null");

        return GuestOrder.builder()
                .firstname(dto.firstname())
                .lastname(dto.lastname())
                .phonenumber(dto.phonenumber())
                .email(dto.email())
                .offer(offer)
                .bookedOffer(BookedOffer.from(offer))
                .orderDate(orderDate)
                .visitDate(dto.visitDate())
                .orderStatus(OrderStatus.NOWE)
                .build();
    }
}
