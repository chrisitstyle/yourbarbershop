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
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.validation.Violation;

import java.time.LocalDate;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;
import static pl.barbershopproject.barbershop.config.TimeConfig.ISO_LOCAL_DATE_PATTERN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_NOT_FUTURE_OR_PLANNED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_SLOT_TAKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_STALE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BEYOND_BOOKING_HORIZON;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.IDEMPOTENCY_KEY_CONFLICT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_APPOINTMENT_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_IDEMPOTENCY_KEY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_RESCHEDULING_RANGE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAYMENT_NOT_ELIGIBLE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNAVAILABLE_START;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNCHANGED_START;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.APPOINTMENT_NOT_FOUND;

/** HTTP endpoints for previewing and applying administrator appointment moves. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Admin Appointment Rescheduling",
        description = "Moving appointments to another time by administrators")
@RequestMapping("/admin/appointments/{type:order|guest-order}/{id}/reschedule")
@AdministratorAccessDocumentation
class AdminReschedulingController {

    private final AdminAppointmentCommandService commandService;
    private final AppointmentReschedulingService reschedulingService;

    /**
     * Accepts either one date or a half-open range of up to 42 days.
     * The exclusive end may be January 1 following the final bookable December.
     *
     * @param type registered or guest order source
     * @param id order key within that source
     * @param date single salon day, mutually exclusive with the range
     * @param from first included day of the range
     * @param to first excluded day of the range
     * @param includeNext also search for the nearest alternative
     * @return candidate starts and optionally the nearest start within 90 days and the booking horizon
     */
    @Operation(summary = "Preview available times for rescheduling an appointment",
            description = "Every requested day must be within the booking horizon. The range end is exclusive.")
    @ApiResponse(responseCode = "200", description = "Available appointment times for rescheduling",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "An ID is out of range (list of violations), or a parameter "
            + "cannot be read or a day is beyond December 31 of next year in Europe/Warsaw (ErrorDTO)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class}),
                    examples = {
                            @ExampleObject(name = "ID out of range", value = INVALID_APPOINTMENT_ID),
                            @ExampleObject(name = "Invalid range", value = INVALID_RESCHEDULING_RANGE),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON)
                    }))
    @ApiResponse(responseCode = "404", ref = APPOINTMENT_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The appointment cannot be moved",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_NOT_FUTURE_OR_PLANNED",
                                    value = APPOINTMENT_NOT_FUTURE_OR_PLANNED),
                            @ExampleObject(name = "PAYMENT_NOT_ELIGIBLE", value = PAYMENT_NOT_ELIGIBLE)
                    }))
    @GetMapping("/availability")
    public ResponseEntity<AppointmentMoveAvailabilityResponse> availability(
            @Parameter(description = "Order type: order for registered customers or guest-order for guests",
                    example = "order")
            @PathVariable String type,
            @Parameter(description = "Order ID within the given type", example = "42") @PathVariable @Positive long id,
            @Parameter(description = "Single day in Europe/Warsaw. Use either date or both from and to")
            @RequestParam(required = false) @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate date,
            @Parameter(description = "First day of the range in Europe/Warsaw, inclusive. Requires to")
            @RequestParam(required = false) @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate from,
            @Parameter(description = "Day after the range, exclusive, at most 42 days after from. Requires from")
            @RequestParam(required = false) @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate to,
            @Parameter(description = "Also find the nearest available start within 90 days of the first day")
            @RequestParam(defaultValue = "false") boolean includeNext
    ) {
        if (date != null) {
            if (from != null || to != null || date.equals(LocalDate.MAX)) {
                throw new InvalidAppointmentRequestException("Invalid range");
            }
            from = date;
            to = date.plusDays(1);
        }

        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reschedulingService.availability(type, id, from, to, includeNext));
    }

    /**
     * Moves a visit through December 31 of next year in Europe/Warsaw, inclusive.
     *
     * @param type registered or guest order source
     * @param id order key within that source
     * @param request proposed start, version and notification preference
     * @param idempotencyKey idempotency key supplied by the administrator
     * @param adminPrincipal authenticated administrator
     * @return the original result of the move, including on replay
     */
    @Operation(summary = "Reschedule an appointment without changing the service or payment",
            description = """
                    The Idempotency-Key does not expire and applies to rescheduling across all administrators.
                    - Same key, appointment, data and administrator: returns 200 with the original response, even if \
                    the appointment has changed since. This differs from administrator booking, which returns the \
                    current state.
                    - Same key with a different appointment or data, or from another administrator: 409.
                    - The key stays bound to the submitted data even if the move is rejected. Retry the same data \
                    with the same key, or use a new key for changed data.""")
    @ApiResponse(responseCode = "200", description = "Rescheduled appointment or the original result on replay",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "Invalid fields or key (list of violations), an unchanged "
            + "start or one in the past, outside opening hours or beyond December 31 of next year in "
            + "Europe/Warsaw (ErrorDTO), or a missing key, malformed JSON or an unreadable date (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid key", value = INVALID_IDEMPOTENCY_KEY),
                            @ExampleObject(name = "Unchanged start", value = UNCHANGED_START),
                            @ExampleObject(name = "Unavailable start", value = UNAVAILABLE_START),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Missing key or malformed JSON", value = STANDARD_BAD_REQUEST),
                            @ExampleObject(name = "Unreadable date", value = STANDARD_BAD_REQUEST)
                    }))
    @ApiResponse(responseCode = "404", ref = APPOINTMENT_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The appointment slot is taken, the version is outdated, the "
            + "appointment cannot be moved, or the key belongs to another request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_SLOT_TAKEN", value = APPOINTMENT_SLOT_TAKEN),
                            @ExampleObject(name = "APPOINTMENT_STALE", value = APPOINTMENT_STALE),
                            @ExampleObject(name = "APPOINTMENT_NOT_FUTURE_OR_PLANNED",
                                    value = APPOINTMENT_NOT_FUTURE_OR_PLANNED),
                            @ExampleObject(name = "PAYMENT_NOT_ELIGIBLE", value = PAYMENT_NOT_ELIGIBLE),
                            @ExampleObject(name = "IDEMPOTENCY_KEY_CONFLICT", value = IDEMPOTENCY_KEY_CONFLICT)
                    }))
    @PostMapping
    public ResponseEntity<AdminReschedulingResponse> move(
            @Parameter(description = "Order type: order for registered customers or guest-order for guests",
                    example = "order")
            @PathVariable String type,
            @Parameter(description = "Order ID within the given type", example = "42") @PathVariable @Positive long id,
            @Valid @RequestBody AdminReschedulingRequest request,
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each move",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")
            @ValidIdempotencyKey @RequestHeader(ApplicationHttpHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal adminPrincipal
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(commandService.move(idempotencyKey, type, id, request, adminPrincipal));
    }
}
