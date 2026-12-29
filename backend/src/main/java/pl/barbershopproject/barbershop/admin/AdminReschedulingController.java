package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentMoveAvailabilityResponse;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.time.LocalDate;
import java.time.LocalDateTime;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/appointments/{type:order|guest-order}/{id}/reschedule")
class AdminReschedulingController {
    private final AppointmentReschedulingService service;
    private final IdempotencyRequestManager idempotency;
    private final IdempotencyRequestHasher hasher;
    private final IdempotencyRetryExecutor retry;

    record Request(@NotNull LocalDateTime newStart, @NotNull @PositiveOrZero Long expectedVersion,
                   boolean sendNotification) {}

    /**
     * Accepts either one date or a half-open range of up to 42 days.
     * The exclusive end may be January 1 following the final bookable December.
     * @return candidate starts and optionally the nearest start within 90 days and the booking horizon
     */
    @Operation(summary = "Preview replacement starts for an existing visit",
            description = "Every requested day must be within the booking horizon. The range end is exclusive.")
    @ApiResponse(responseCode = "200", description = "Replacement starts")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/availability")
    public ResponseEntity<AppointmentMoveAvailabilityResponse> availability(
            @PathVariable String type, @PathVariable @Positive long id,
            @RequestParam(required = false) LocalDate date, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "false") boolean includeNext) {
        if (date != null) {
            if (from != null || to != null || date.equals(LocalDate.MAX)) {
                throw new IllegalArgumentException("Invalid range");
            }
            from = date;
            to = date.plusDays(1);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.availability(type, id, from, to, includeNext));
    }

    /** Moves the visit through December 31 of next year in Europe/Warsaw, inclusive, or replays a completed move. */
    @Operation(summary = "Reschedule a visit without changing its service or payment")
    @ApiResponse(responseCode = "200", description = "Rescheduled visit or original replay result")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @PostMapping
    @CacheEvict(value = "guestOrders", allEntries = true)
    public ResponseEntity<AppointmentReschedulingService.Result> move(
            @PathVariable String type, @PathVariable @Positive long id,
            @Valid @RequestBody Request request, @ValidIdempotencyKey @RequestHeader("Idempotency-Key") String key,
            @AuthenticationPrincipal UserPrincipal admin) {
        String hash = hasher.hash(type, id, request.newStart(), request.expectedVersion(), request.sendNotification());
        long requestId = retry.executeWithCollisionRetry(() -> idempotency.registerRescheduling(key, hash, admin.userId()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.move(requestId, type, id, request, admin));
    }
}
