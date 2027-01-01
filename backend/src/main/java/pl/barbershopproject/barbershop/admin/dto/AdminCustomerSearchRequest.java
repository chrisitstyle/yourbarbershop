package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Searches registered customers for an administrator booking.
 *
 * @param query name or email fragment, between 2 and 128 characters
 */
@Schema(name = "CustomerSearch")
public record AdminCustomerSearchRequest(
        @Schema(description = "Fragment of the name or email address", example = "Kowal")
        @NotBlank @Size(min = 2, max = 128) String query
) {}
