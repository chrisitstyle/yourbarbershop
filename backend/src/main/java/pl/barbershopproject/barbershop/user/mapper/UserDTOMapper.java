package pl.barbershopproject.barbershop.user.mapper;

import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.dto.UserDTO;
import pl.barbershopproject.barbershop.user.dto.UserOrdersDTO;

import java.util.List;

/** Maps a user profile and its order history without exposing credentials. */
public final class UserDTOMapper {

    private UserDTOMapper() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param user customer with an accessible order history
     * @return profile with one summary per order in the original collection order
     */
    public static UserDTO toDTO(User user) {
        List<UserOrdersDTO> orderHistory = user.getUserOrders().stream()
                .map(UserOrdersDTOMapper::toOrdersInUserDTO)
                .toList();

        return new UserDTO(
                user.getIdUser(),
                user.getFirstname(),
                user.getLastname(),
                user.getEmail(),
                user.getRole(),
                orderHistory
        );
    }

    /**
     * Retained for future use when only the user's profile fields are needed.
     * The result omits credentials and order history and must not replace a managed user.
     *
     * @param userDTO source of the user ID, name, email and role
     * @return a new, partially populated user
     */
    @SuppressWarnings("unused")
    public static User toEntity(UserDTO userDTO) {
        User user = new User();
        user.setIdUser(userDTO.idUser());
        user.setFirstname(userDTO.firstname());
        user.setLastname(userDTO.lastname());
        user.setEmail(userDTO.email());
        user.setRole(userDTO.role());

        return user;
    }
}
