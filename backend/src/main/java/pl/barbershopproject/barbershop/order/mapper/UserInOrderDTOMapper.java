package pl.barbershopproject.barbershop.order.mapper;

import pl.barbershopproject.barbershop.order.dto.UserInOrderDTO;
import pl.barbershopproject.barbershop.user.User;

/** Maps only the customer identity and contact fields exposed on a registered order. */
public final class UserInOrderDTOMapper {

    private UserInOrderDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param user customer linked to the order, or {@code null} for an unlinked order
     * @return customer details without credentials, role or order history, or {@code null} if unlinked
     */
    public static UserInOrderDTO toDTO(User user) {
        if (user == null) {
            return null;
        }

        return new UserInOrderDTO(
                user.getIdUser(),
                user.getFirstname(),
                user.getLastname(),
                user.getEmail()
        );
    }
}
