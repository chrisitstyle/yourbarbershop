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
public record AppointmentStartResponse(LocalDate date, String time) {}
