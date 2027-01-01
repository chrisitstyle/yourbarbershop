package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.time.LocalDate;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;

/** HTTP endpoints for previewing and applying administrator appointment moves. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/appointments/{type:order|guest-order}/{id}/reschedule")
@ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT", content = @Content)
@ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content)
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
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/availability")
    public ResponseEntity<AppointmentMoveAvailabilityResponse> availability(
            @PathVariable String type,
            @PathVariable @Positive long id,
            @RequestParam(required = false) LocalDate date,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "false") boolean includeNext
    ) {
        if (date != null) {
            if (from != null || to != null || date.equals(LocalDate.MAX)) {
                throw new IllegalArgumentException("Invalid range");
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
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @ApiResponse(responseCode = "404", description = "Appointment not found", content = @Content)
    @ApiResponse(responseCode = "409",
            description = "Appointment slot is taken, the version is outdated, the appointment "
            + "cannot be moved, or the key conflicts with another request", content = @Content)
    @PostMapping
    public ResponseEntity<AdminReschedulingResponse> move(
            @PathVariable String type,
            @PathVariable @Positive long id,
            @Valid @RequestBody AdminReschedulingRequest request,
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each move",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")
            @ValidIdempotencyKey @RequestHeader("Idempotency-Key") String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal adminPrincipal
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(commandService.move(idempotencyKey, type, id, request, adminPrincipal));
    }
}
