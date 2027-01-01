package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.util.StringUtils;
import pl.barbershopproject.barbershop.admin.AdminAppointmentCustomerType;

import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_FIRST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_LAST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_PHONE_NUMBER_LENGTH;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/**
 * Identifies an account or supplies guest contact details before whitespace stripping.
 *
 * @param type booking mode
 * @param userId required for registered customers and absent for guests
 * @param firstName guest's given name
 * @param lastName guest's family name
 * @param phone guest's phone number
 * @param email optional guest email address
 */
@Schema(name = "Customer", description = "REGISTERED requires userId and no contact fields. "
        + "GUEST requires nonblank firstName, lastName and phone, accepts an optional email and no userId",
        example = """
                {"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"+48500600700",\
                "email":"anna.nowak@example.com"}""")
public record AdminAppointmentCustomerRequestDTO(
        @Schema(description = "Booking for an existing account or for a guest")
        @NotNull AdminAppointmentCustomerType type,
        @Schema(description = "Account ID. Required for REGISTERED, omitted or null for GUEST",
                minimum = "1", nullable = true)
        @Positive Long userId,

        @Schema(description = "Required for GUEST, omitted or null for REGISTERED",
                maxLength = MAX_FIRST_NAME_LENGTH, nullable = true)
        @CodePointLength(max = MAX_FIRST_NAME_LENGTH, message = "{jakarta.validation.constraints.Size.message}")
        String firstName,

        @Schema(description = "Required for GUEST, omitted or null for REGISTERED",
                maxLength = MAX_LAST_NAME_LENGTH, nullable = true)
        @CodePointLength(max = MAX_LAST_NAME_LENGTH, message = "{jakarta.validation.constraints.Size.message}")
        String lastName,

        @Schema(description = "Required for GUEST, omitted or null for REGISTERED",
                maxLength = MAX_PHONE_NUMBER_LENGTH, nullable = true)
        @CodePointLength(max = MAX_PHONE_NUMBER_LENGTH, message = "{jakarta.validation.constraints.Size.message}")
        String phone,

        @Schema(description = "Optional for GUEST, omitted or null for REGISTERED",
                maxLength = MAX_EMAIL_LENGTH, types = {"string", "null"})
        @Email
        @CodePointLength(max = MAX_EMAIL_LENGTH, message = "{jakarta.validation.constraints.Size.message}")
        String email
) {

    /**
     * @return whether the request supplies only an account ID or the required guest
     *         details without an account ID, according to the selected mode
     */
    @Schema(hidden = true)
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
