package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;

import java.time.LocalDate;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;
import static pl.barbershopproject.barbershop.config.TimeConfig.ISO_LOCAL_DATE_PATTERN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.CALENDAR_RANGE_TOO_LONG;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_CALENDAR_FILTERS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_CALENDAR_SEARCH_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.APPOINTMENT_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@Tag(name = "Admin Appointment Calendar",
        description = "Salon calendar with search, appointment details and a live stream of changes")
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
public class AdminAppointmentCalendarController {
    private final AppointmentCalendarService calendarService;

    @Operation(summary = "Get the salon calendar for up to 42 days",
            description = "The start date is inclusive and the end date is exclusive.")
    @ApiResponse(responseCode = "200", description = "Opening hours and appointments in the range",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "A date cannot be read or the range is invalid (ErrorDTO), "
            + "or a date is missing (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Range too long", value = CALENDAR_RANGE_TOO_LONG),
                            @ExampleObject(name = "Missing parameter", value = STANDARD_BAD_REQUEST)
                    }))
    @GetMapping("/admin/appointments/calendar")
    public ResponseEntity<AppointmentCalendarResponse> calendar(
            @Parameter(description = "First day of the range in Europe/Warsaw, inclusive", example = "2027-08-16")
            @RequestParam @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate from,
            @Parameter(description = "Day after the range, exclusive, at most 42 days after from",
                    example = "2027-08-23")
            @RequestParam @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate to
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.getCalendar(from, to));
    }

    @Operation(summary = "Search the appointment calendar",
            description = "Returns matching appointments and a separate list of service names for the calendar filters.")
    @ApiResponse(responseCode = "200", description = "Matching appointments and service names",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "An invalid range or filter combination (ErrorDTO), or "
            + "invalid fields, malformed JSON or an unreadable date (problem details)",
            content = {
                    @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorDTO.class),
                            examples = @ExampleObject(name = "Invalid filters", value = INVALID_CALENDAR_FILTERS)),
                    @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(name = "Invalid request body",
                                    value = INVALID_CALENDAR_SEARCH_PROBLEM))
            })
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
    @ApiResponse(responseCode = "400", description = "The appointment ID is invalid",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_ID)))
    @ApiResponse(responseCode = "404", ref = APPOINTMENT_NOT_FOUND)
    @GetMapping("/admin/appointments/calendar/{type}/{id}")
    public ResponseEntity<AppointmentCalendarDetailsResponse> details(
            @Parameter(description = "Order type: order for registered customers or guest-order for guests",
                    example = "order")
            @PathVariable String type,
            @Parameter(description = "Order ID within the given type", example = "42") @PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendarService.getAppointmentDetails(type, id));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    public ProblemDetail invalidRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid calendar search request");
    }
}
