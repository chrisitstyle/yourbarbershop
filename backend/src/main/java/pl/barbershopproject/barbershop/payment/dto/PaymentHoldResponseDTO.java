package pl.barbershopproject.barbershop.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Timing reference for selecting a payment method before booking.
 *
 * @param seconds configured local checkout hold in whole seconds
 * @param serverTime absolute server time at response creation
 */
@Schema(name = "HoldDuration",
        description = "Minimum lead time for a new online booking, independent of Stripe session expiry",
        requiredProperties = {"seconds", "serverTime"})
public record PaymentHoldResponseDTO(
        @Schema(description = "Required lead time in seconds, inclusive", example = "900") long seconds,
        @Schema(description = "Server time in UTC", example = "2027-01-16T12:00:00Z") Instant serverTime
) {
}
