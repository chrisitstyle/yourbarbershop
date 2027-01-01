package pl.barbershopproject.barbershop.appointment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalTime;

/**
 * Recurring salon hours for one weekday. Null fields are omitted from the response.
 *
 * @param closed true on closed days, otherwise null
 * @param open salon-local opening time, null on closed days
 * @param close salon-local closing time, null on closed days
 */
@Schema(name = "OpeningHours")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AppointmentCalendarOpeningHoursResponse(
        @Schema(description = "True on closed days, otherwise omitted") Boolean closed,
        @Schema(description = "Opening time in HH:mm format, omitted on closed days", example = "09:00")
        @JsonFormat(pattern = "HH:mm") LocalTime open,
        @Schema(description = "Closing time in HH:mm format, omitted on closed days", example = "20:00")
        @JsonFormat(pattern = "HH:mm") LocalTime close
) {}
