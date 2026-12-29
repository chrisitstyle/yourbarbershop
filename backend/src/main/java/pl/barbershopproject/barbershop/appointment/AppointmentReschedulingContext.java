package pl.barbershopproject.barbershop.appointment;

import java.time.LocalDateTime;

/**
 * Snapshot of a visit eligible for a move preview. The write rechecks eligibility and version.
 *
 * @param owner verified order key identifying the units that the visit may reuse
 * @param currentStart salon-local start to exclude from the alternatives
 * @param durationMinutes booked service duration, excluding the buffer
 * @param bufferMinutes additional time blocked after the service
 * @param version order version at the time of the preview
 * @param referenceTime salon-local time shared by eligibility, horizon and available-start checks
 */
public record AppointmentReschedulingContext(
        AppointmentSlotOwner owner, LocalDateTime currentStart, int durationMinutes, int bufferMinutes,
        long version, LocalDateTime referenceTime
) {}
