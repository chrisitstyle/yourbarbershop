package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;

import java.time.LocalDate;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_OR_MISSING_PARAMETER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_PARAMETER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_PARAMETER_OR_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.RESOURCE_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
public class AdminAppointmentCalendarController {
    private final AppointmentCalendarService calendarService;

    @Operation(summary = "Get the salon calendar for up to 42 days",
            description = "The start date is inclusive and the end date is exclusive.")
    @ApiResponse(responseCode = "200", description = "Opening hours and appointments in the range",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", ref = INVALID_OR_MISSING_PARAMETER)
    @GetMapping("/admin/appointments/calendar")
    public ResponseEntity<AppointmentCalendarResponse> calendar(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.getCalendar(from, to));
    }

    @Operation(summary = "Search the appointment calendar",
            description = "Returns matching appointments and a separate list of service names for the calendar filters.")
    @ApiResponse(responseCode = "200", description = "Matching appointments and service names",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", ref = INVALID_PARAMETER_OR_PROBLEM)
    @PostMapping("/admin/appointments/calendar/search")
    public ResponseEntity<AppointmentCalendarSearchResponse> search(
            @Valid @RequestBody AppointmentCalendarSearchRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.searchAppointments(request));
    }

    @Operation(summary = "Get appointment details",
            description = "Use both the order type and ID because registered and guest orders can share an ID.")
    @ApiResponse(responseCode = "200", description = "Appointment details",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", ref = INVALID_PARAMETER)
    @ApiResponse(responseCode = "404", ref = RESOURCE_NOT_FOUND)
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
