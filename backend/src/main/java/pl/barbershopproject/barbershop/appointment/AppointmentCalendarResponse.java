package pl.barbershopproject.barbershop.appointment;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public record AppointmentCalendarResponse(
        String timeZone,
        Map<DayOfWeek, OpeningHours> openingHours,
        List<Visit> appointments
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OpeningHours(
            Boolean closed,
            @JsonFormat(pattern = "HH:mm") LocalTime open,
            @JsonFormat(pattern = "HH:mm") LocalTime close
    ) {}

    public record Visit(
            String id, String customerDisplayName, String serviceName,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime blockedUntil,
            OrderStatus appointmentStatus, long version, boolean canReschedule
    ) {}
}
