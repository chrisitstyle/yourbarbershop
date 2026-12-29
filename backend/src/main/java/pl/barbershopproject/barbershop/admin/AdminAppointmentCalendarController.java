package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarService;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchRequest;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchResponse;

import java.time.LocalDate;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AdminAppointmentCalendarController {
    private final AppointmentCalendarService calendarService;

    @Operation(summary = "Read the salon calendar for a half-open range of up to 42 days")
    @GetMapping("/admin/appointments/calendar")
    public ResponseEntity<AppointmentCalendarResponse> calendar(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.getCalendar(from, to));
    }

    @PostMapping("/admin/appointments/calendar/search")
    public ResponseEntity<AppointmentCalendarSearchResponse> search(
            @Valid @RequestBody AppointmentCalendarSearchRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.searchAppointments(request));
    }

    @GetMapping("/admin/appointments/calendar/{type}/{id}")
    public ResponseEntity<AppointmentCalendarDetailsResponse> details(@PathVariable String type, @PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.getAppointmentDetails(type, id));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    public ProblemDetail invalidRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid calendar search request");
    }
}
