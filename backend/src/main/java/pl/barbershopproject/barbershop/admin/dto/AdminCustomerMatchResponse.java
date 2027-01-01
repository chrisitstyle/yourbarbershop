package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Registered customer returned by the administrator's booking search.
 *
 * @param id user account identifier
 * @param displayName customer's given and family names
 * @param maskedEmail partially hidden email address, or null if unavailable
 * @param canNotify whether the search found an email address with a nonempty local part
 */
@Schema(name = "CustomerMatch",
        requiredProperties = {"id", "displayName", "maskedEmail", "canNotify"})
public record AdminCustomerMatchResponse(
        @Schema(description = "User account ID", example = "5") long id,
        @Schema(example = "Jan Kowalski") String displayName,
        @Schema(description = "Partially hidden email address, or null when unavailable",
                example = "j•••@example.com", nullable = true)
        String maskedEmail,
        @Schema(description = "Whether an email address is available for notifications", example = "true")
        boolean canNotify
) {}
