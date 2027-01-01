package pl.barbershopproject.barbershop.appointment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One candidate in a customer or administrator preview.
 *
 * @param time salon-local start time in HH:mm format
 * @param available whether the requested interval fits at this start
 */
@Schema(name = "Slot",
        requiredProperties = {"time", "available"})
public record AppointmentSlotResponse(String time, boolean available) {}
