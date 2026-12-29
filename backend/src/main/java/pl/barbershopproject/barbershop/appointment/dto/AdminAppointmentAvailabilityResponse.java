package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailability;
import pl.barbershopproject.barbershop.appointment.MonthlyAppointmentAvailability;

import java.time.LocalDate;
import java.util.List;

/**
 * Administrator preview on the five-minute grid, including unavailable candidates.
 *
 * @param offerId selected service ID, or null when checking individual units
 * @param date requested salon-local day
 * @param timeZone salon time zone ID
 * @param intervalMinutes spacing between candidate starts
 * @param closed whether the salon is closed on the requested day
 * @param slots chronological candidates with availability flags
 * @param nearest first available start within the search window, or null if absent or not requested
 */
@Schema(name = "AdminAvailability")
public record AdminAppointmentAvailabilityResponse(
        Long offerId, LocalDate date, String timeZone, int intervalMinutes, boolean closed,
        List<AppointmentAvailability.Slot> slots, MonthlyAppointmentAvailability.Start nearest
) {}
