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
        long id,
        String displayName,
        @Schema(nullable = true) String maskedEmail,
        boolean canNotify
) {}
