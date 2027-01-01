package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncident;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncidentQuery;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentRefundService;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentRefundConflictException;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentVerificationUnavailableException;

import java.io.IOException;
import java.security.Principal;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

@RestController
@RequestMapping("/admin/payment-incidents/late-payments")
@RequiredArgsConstructor
@Tag(name = "Late payment incidents")
@SecurityRequirement(name = "bearerAuth")
public class AdminLatePaymentController {
    private final LatePaymentIncidentQuery incidents;
    private final LatePaymentRefundService refunds;

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail operationError(ResponseStatusException exception) {
        return exception.getBody();
    }

    @ExceptionHandler(LatePaymentRefundConflictException.class)
    public ProblemDetail refundConflict(LatePaymentRefundConflictException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(LatePaymentVerificationUnavailableException.class)
    public ProblemDetail verificationUnavailable(LatePaymentVerificationUnavailableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage());
    }

    @GetMapping
    @Operation(summary = "List immutable late capture incidents, newest first")
    @ApiResponse(responseCode = "200", description = "Incidents matching the filters")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT", content = @Content)
    @ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content)
    public LatePaymentIncidentQuery.IncidentPage list(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
            @Parameter(schema = @Schema(allowableValues = {"ORDER", "GUEST_ORDER"}))
            @RequestParam(required = false) EntityType reservationType,
            @RequestParam(required = false) LatePaymentIncident.HandlingStatus handlingStatus,
            @RequestParam(required = false) PaymentMethod paymentMethod,
            @RequestParam(required = false) @Min(1) Long reservationId) {
        if (reservationType != null && reservationType != EntityType.ORDER && reservationType != EntityType.GUEST_ORDER) {
            throw new ResponseStatusException(BAD_REQUEST, "Expected ORDER or GUEST_ORDER");
        }
        return incidents.list(reservationType, reservationId, paymentMethod, handlingStatus, page, size);
    }

    @GetMapping("/{incidentId}")
    @Operation(summary = "Read the current reservation, payment and refund outcome for one capture")
    @ApiResponse(responseCode = "200", description = "Current incident outcome")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT", content = @Content)
    @ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content)
    public LatePaymentIncident get(@PathVariable @Min(1) long incidentId) {
        return incidents.get(incidentId);
    }

    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current incident outcome", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Unexpected input", content = @Content),
            @ApiResponse(responseCode = "401", description = "Authentication required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Capture incident not found",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "409", description = "Capture or refund history requires review",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "502", description = "Stripe verification unavailable",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    })
    @PostMapping("/{incidentId}/refund")
    @Operation(summary = "Verify and initiate or reconcile a full refund", description =
            "Accepts no body. Repeated decisions use the same local refund. Only RESOLVED confirms full reimbursement.")
    public LatePaymentIncident refund(@PathVariable @Min(1) long incidentId, Principal principal,
            HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getContentLengthLong() > 0
                || !request.getParameterMap().isEmpty() || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(BAD_REQUEST, "Unexpected refund parameters");
        }
        return refunds.refund(incidentId, principal.getName());
    }
}
