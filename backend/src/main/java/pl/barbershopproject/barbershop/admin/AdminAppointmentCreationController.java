package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationResponse;
import pl.barbershopproject.barbershop.admin.dto.AdminCustomerMatchResponse;
import pl.barbershopproject.barbershop.admin.dto.AdminCustomerSearchRequest;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.appointment.dto.AdminAppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.validation.Violation;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;
import static pl.barbershopproject.barbershop.config.TimeConfig.ISO_LOCAL_DATE_PATTERN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_SLOT_TAKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BEYOND_BOOKING_HORIZON;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.CUSTOMER_SEARCH_TOO_SHORT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.IDEMPOTENCY_KEY_CONFLICT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_APPOINTMENT_REQUEST_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_CUSTOMER_SEARCH_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_IDEMPOTENCY_KEY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_APPOINTMENT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_CUSTOMER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_OFFER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAST_DATE_OR_MISSING_OFFER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNAVAILABLE_START;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.OFFER_NOT_FOUND;

/** HTTP endpoints for administrator bookings and their availability and customer previews. */
@RestController
@RequestMapping("/admin/appointments")
@RequiredArgsConstructor
@Tag(name = "Admin Appointment Booking",
        description = "Booking appointments for registered customers and guests by administrators")
@AdministratorAccessDocumentation
public class AdminAppointmentCreationController {

    private final AdminAppointmentCommandService commandService;
    private final AppointmentAvailabilityService availabilityService;
    private final AdminAppointmentCreationService creationService;

    /**
     * Books a visit through December 31 of next year in Europe/Warsaw, inclusive.
     *
     * @param request service, start, customer and confirmation preference
     * @param idempotencyKey idempotency key supplied by the administrator
     * @param adminPrincipal authenticated administrator
     * @return the booking and its calendar location, including on replay
     */
    @Operation(summary = "Book a registered customer or guest appointment at five-minute intervals",
            description = """
                    The Idempotency-Key does not expire and applies to administrator bookings across all administrators.
                    - Same key, data and administrator: returns 201 with the current state of the original booking, \
                    including later moves or cancellation. This differs from rescheduling, which returns the \
                    original response.
                    - If that booking was deleted: 404.
                    - Same key with different data or from another administrator: 409.
                    - The key stays bound to the submitted data even if the booking is rejected. Retry the same \
                    data with the same key, or use a new key for changed data.""")
    @ApiResponse(responseCode = "201", description = "Appointment created, or its current state on replay", headers = {
            @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER),
            @Header(name = HttpHeaders.LOCATION, required = true,
                    description = "Path of the appointment in the calendar",
                    schema = @Schema(type = "string", format = "uri-reference"))
    })
    @ApiResponse(responseCode = "400", description = "Invalid key or customer data (list of violations), a start "
            + "in the past, outside opening hours or beyond December 31 of next year in Europe/Warsaw (ErrorDTO), "
            + "a missing key (StandardError), or invalid fields, malformed JSON or an unreadable date (problem details)",
            content = {
                @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid key", value = INVALID_IDEMPOTENCY_KEY),
                            @ExampleObject(name = "Unavailable start", value = UNAVAILABLE_START),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Missing key", value = STANDARD_BAD_REQUEST)
                    }),
                @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Invalid request body",
                            value = INVALID_APPOINTMENT_REQUEST_PROBLEM))
            })
    @ApiResponse(responseCode = "404", description = "The offer, the customer or the originally created "
            + "appointment does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "Offer not found", value = MISSING_OFFER),
                            @ExampleObject(name = "Customer not found", value = MISSING_CUSTOMER),
                            @ExampleObject(name = "Deleted appointment on replay", value = MISSING_APPOINTMENT)
                    }))
    @ApiResponse(responseCode = "409", description = "The appointment slot is taken or the key belongs to another "
            + "request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_SLOT_TAKEN", value = APPOINTMENT_SLOT_TAKEN),
                            @ExampleObject(name = "IDEMPOTENCY_KEY_CONFLICT", value = IDEMPOTENCY_KEY_CONFLICT)
                    }))
    @PostMapping
    public ResponseEntity<AdminAppointmentCreationResponse> create(
            @Valid @RequestBody AdminAppointmentCreationRequestDTO request,
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each booking",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")
            @ValidIdempotencyKey @RequestHeader(ApplicationHttpHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal adminPrincipal
    ) {
        AdminAppointmentCreationResponse createdAppointment =
                commandService.create(idempotencyKey, request, adminPrincipal);
        URI location = URI.create("/admin/appointments/calendar/" + createdAppointment.id().replace(':', '/'));

        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(createdAppointment);
    }

    /**
     * @param date requested salon day within the booking horizon
     * @param offerId service to fit, or omitted to preview individual units
     * @param includeNext find a start for this service within 90 days including the requested day
     * @return the five-minute grid and optional nearest start, both bounded by the horizon
     */
    @Operation(summary = "Preview available appointment times for administrators",
            description = "Nearest-start searches stop after 90 days or on the last bookable day, whichever comes first.")
    @ApiResponse(responseCode = "200", description = "Administrator availability",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "A parameter cannot be read or the date is in the past or "
            + "beyond December 31 of next year in Europe/Warsaw (ErrorDTO), or the date is missing "
            + "(StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Past date or missing offer", value = PAST_DATE_OR_MISSING_OFFER),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Missing parameter", value = STANDARD_BAD_REQUEST)
                    }))
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @GetMapping("/availability")
    public ResponseEntity<AdminAppointmentAvailabilityResponse> availability(
            @Parameter(description = "Day in Europe/Warsaw, from today to December 31 of next year",
                    example = "2027-08-17")
            @RequestParam @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate date,
            @Parameter(description = "ID of the service that must fit. Omit it to check single five-minute units. "
                    + "Required with includeNext")
            @RequestParam(required = false) Long offerId,
            @Parameter(description = "Also find the nearest available start within 90 days including the given day")
            @RequestParam(defaultValue = "false") boolean includeNext
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(availabilityService.adminAvailability(offerId, date, includeNext));
    }

    /**
     * Finds registered customers without exposing their full email addresses.
     *
     * @param request name or email fragment
     * @return up to ten matching customers
     */
    @Operation(summary = "Search registered customers",
            description = "Returns up to ten customers whose name or email address matches the search text.")
    @ApiResponse(responseCode = "200", description = "Matching customers",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "Fewer than two characters without the surrounding whitespace "
            + "(ErrorDTO), or an invalid, missing or malformed JSON body (problem details)",
            content = {
                    @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorDTO.class),
                            examples = @ExampleObject(name = "Too short without surrounding whitespace",
                                    value = CUSTOMER_SEARCH_TOO_SHORT)),
                    @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(name = "Invalid request body",
                                    value = INVALID_CUSTOMER_SEARCH_PROBLEM))
            })
    @PostMapping("/customers/search")
    public ResponseEntity<List<AdminCustomerMatchResponse>> search(
            @Valid @RequestBody AdminCustomerSearchRequest request
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(creationService.searchCustomers(request.query()));
    }

    /** Returns the same client error for unreadable and invalid request bodies. */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    public ProblemDetail invalidRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid administrator appointment request");
    }
}
