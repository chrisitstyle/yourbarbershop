package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarResponse;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarService;

import java.time.LocalDate;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AdminAppointmentCalendarController {
    private final AppointmentCalendarService calendar;

    @Operation(summary = "Read the salon calendar for a half-open range of up to 42 days")
    @GetMapping("/admin/appointments/calendar")
    public ResponseEntity<AppointmentCalendarResponse> calendar(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(calendar.read(from, to));
    }
}
