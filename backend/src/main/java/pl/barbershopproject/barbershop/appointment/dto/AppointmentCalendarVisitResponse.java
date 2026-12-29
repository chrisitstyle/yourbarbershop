package pl.barbershopproject.barbershop.appointment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Visit summary shared by the calendar and search results, without contact details.
 *
 * @param id calendar ID combining the order type and its numeric key
 * @param customerDisplayName abbreviated customer name, or null when unavailable
 * @param serviceName service name recorded at booking
 * @param start salon-local visit start
 * @param end end of service, excluding the buffer
 * @param blockedUntil end including the buffer, or the service end for a cancelled visit
 * @param appointmentStatus current order status
 * @param version order version observed by the calendar
 * @param canReschedule whether this visit is eligible for a move
 */
@Schema(name = "Visit")
public record AppointmentCalendarVisitResponse(
        String id, String customerDisplayName, String serviceName,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime blockedUntil,
        OrderStatus appointmentStatus, long version, boolean canReschedule
) {}
