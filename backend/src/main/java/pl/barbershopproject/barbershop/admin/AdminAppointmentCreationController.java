package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/** HTTP endpoints for administrator bookings and their availability and customer previews. */
@RestController
@RequestMapping("/admin/appointments")
@RequiredArgsConstructor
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
    @Operation(summary = "Book a registered customer or guest appointment at five-minute intervals")
    @ApiResponse(responseCode = "201", description = "Appointment created or replayed")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @PostMapping
    public ResponseEntity<AdminAppointmentCreationResponse> create(
            @Valid @RequestBody AdminAppointmentCreationRequestDTO request,
            @ValidIdempotencyKey @RequestHeader("Idempotency-Key") String idempotencyKey,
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
    @ApiResponse(responseCode = "200", description = "Administrator availability")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/availability")
    public ResponseEntity<AdminAppointmentAvailabilityResponse> availability(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long offerId,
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
