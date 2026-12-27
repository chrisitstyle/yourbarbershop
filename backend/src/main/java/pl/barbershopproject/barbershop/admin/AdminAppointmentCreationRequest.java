package pl.barbershopproject.barbershop.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

public record AdminAppointmentCreationRequest(
        @NotNull @Positive Long offerId,
        @NotNull LocalDateTime start,
        boolean sendConfirmation,
        @NotNull @Valid Customer customer
) {
    public enum CustomerType { REGISTERED, GUEST }

    public record Customer(
            @NotNull CustomerType type,
            @Positive Long userId,
            @Size(max = 45) String firstName,
            @Size(max = 45) String lastName,
            @Size(max = 45) String phone,
            @Email @Size(max = 45) String email
    ) {
        @AssertTrue(message = "Invalid customer data")
        public boolean isValidCustomer() {
            return switch (type) {
                case null -> false;
                case REGISTERED -> userId != null && firstName == null && lastName == null && phone == null && email == null;
                case GUEST -> userId == null && StringUtils.hasText(firstName) && StringUtils.hasText(lastName)
                        && StringUtils.hasText(phone);
            };
        }
    }
}
