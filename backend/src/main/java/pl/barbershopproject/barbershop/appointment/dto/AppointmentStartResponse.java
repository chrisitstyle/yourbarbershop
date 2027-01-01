package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * Nearest available start found for the selected service.
 *
 * @param date salon-local day
 * @param time salon-local start time in HH:mm format
 */
@Schema(name = "Start", description = "Nearest available start, or null if none was found or requested",
        types = {"object", "null"},
        requiredProperties = {"date", "time"})
public record AppointmentStartResponse(
        @Schema(description = "Day in Europe/Warsaw", example = "2027-08-17") LocalDate date,
        @Schema(description = "Start in Europe/Warsaw in HH:mm format", example = "14:30") String time
) {}
