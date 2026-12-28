package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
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
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/admin/appointments")
@RequiredArgsConstructor
public class AdminAppointmentCreationController {
    private final AppointmentAvailabilityService availability;
    private final AdminAppointmentCreationService creation;
    private final IdempotencyRequestManager idempotency;
    private final IdempotencyRequestHasher hasher;
    private final IdempotencyRetryExecutor retry;

    /** Creates a registered or guest visit through December 31 of next year in Europe/Warsaw, inclusive. */
    @Operation(summary = "Book a customer or guest visit on the five-minute grid")
    @ApiResponse(responseCode = "201", description = "Appointment created or replayed")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @PostMapping
    @Caching(evict = {
            @CacheEvict(value = "orders", allEntries = true, condition = "#request.customer().type().name() == 'REGISTERED'"),
            @CacheEvict(value = "guestOrders", allEntries = true, condition = "#request.customer().type().name() == 'GUEST'")
    })
    public ResponseEntity<AdminAppointmentCreationService.CreatedAppointment> create(
            @Valid @RequestBody AdminAppointmentCreationRequest request,
            @ValidIdempotencyKey @RequestHeader("Idempotency-Key") String key,
            @AuthenticationPrincipal UserPrincipal admin
    ) {
        var customer = request.customer();
        String hash = hasher.hash(request.offerId(), request.start(), request.sendConfirmation(),
                customer.type(), customer.userId(), customer.firstName(), customer.lastName(), customer.phone(), customer.email());
        long requestId = retry.executeWithCollisionRetry(() -> idempotency.registerAdminAppointment(key, hash, admin.userId()));
        var created = creation.create(requestId, request, admin);
        return ResponseEntity.created(URI.create("/admin/appointments/calendar/" + created.id().replace(':', '/')))
                .cacheControl(CacheControl.noStore()).body(created);
    }

    /**
     * @param date requested salon day within the booking horizon
     * @param offerId service to fit, or omitted to preview individual units
     * @param includeNext find a start for this service within 90 days including the requested day
     * @return the five-minute grid and optional nearest start, both bounded by the horizon
     */
    @Operation(summary = "Preview administrator starts",
            description = "Nearest-start searches stop after 90 days or on the last bookable day, whichever comes first.")
    @ApiResponse(responseCode = "200", description = "Administrator availability")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/availability")
    public ResponseEntity<AppointmentAvailabilityService.AdminAvailability> availability(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long offerId,
            @RequestParam(defaultValue = "false") boolean includeNext
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(availability.adminAvailability(offerId, date, includeNext));
    }

    @PostMapping("/customers/search")
    public ResponseEntity<List<AdminAppointmentCreationService.CustomerMatch>> search(@Valid @RequestBody CustomerSearch request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(creation.searchCustomers(request.query()));
    }

    record CustomerSearch(@NotBlank @Size(min = 2, max = 128) String query) {}

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    public ProblemDetail invalidRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid administrator appointment request");
    }
}
