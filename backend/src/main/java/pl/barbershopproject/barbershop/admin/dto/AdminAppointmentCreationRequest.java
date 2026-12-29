package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * Administrator booking for a registered customer or a guest.
 *
 * @param offerId identifier of the service to book
 * @param start requested salon-local start time
 * @param sendConfirmation whether to request email confirmation
 * @param customer account reference or guest contact details
 */
@Schema(name = "AdminAppointmentCreationRequest")
public record AdminAppointmentCreationRequest(
        @NotNull @Positive Long offerId,
        @NotNull LocalDateTime start,
        boolean sendConfirmation,
        @NotNull @Valid Customer customer
) {

    /** Selects the customer fields required for the booking. */
    public enum CustomerType {
        /** Reference an existing user account. */
        REGISTERED,

        /** Supply contact details without an account. */
        GUEST
    }

    /**
     * Identifies a customer using exactly one of the supported booking modes.
     *
     * @param type booking mode
     * @param userId required for registered customers and absent for guests
     * @param firstName guest's given name
     * @param lastName guest's family name
     * @param phone guest's phone number
     * @param email optional guest email address
     */
    public record Customer(
            @NotNull CustomerType type,
            @Positive Long userId,
            @Size(max = 45) String firstName,
            @Size(max = 45) String lastName,
            @Size(max = 45) String phone,
            @Email @Size(max = 45) String email
    ) {

        /**
         * @return whether the request supplies only an account ID or the required guest
         *         details without an account ID, according to the selected mode
         */
        @AssertTrue(message = "Invalid customer data")
        public boolean isValidCustomer() {
            return switch (type) {
                case null -> false;
                case REGISTERED -> userId != null && firstName == null
                        && lastName == null && phone == null && email == null;
                case GUEST -> userId == null && StringUtils.hasText(firstName) && StringUtils.hasText(lastName)
                        && StringUtils.hasText(phone);
            };
        }
    }
}
