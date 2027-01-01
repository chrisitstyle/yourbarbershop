package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncident;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentIncidentQuery;
import pl.barbershopproject.barbershop.payment.refund.LatePaymentRefundService;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentRefundConflictException;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentVerificationUnavailableException;

import java.io.IOException;
import java.security.Principal;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_LATE_PAYMENT_ID_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.LATE_PAYMENT_MISMATCH_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.LATE_PAYMENT_NOT_VERIFIED_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_LATE_PAYMENT_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_REFUNDED_LATE_PAYMENT_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNEXPECTED_REFUND_PARAMETERS_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_INCIDENT_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_RESERVATION_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNSUPPORTED_RESERVATION_TYPE_PROBLEM;

@RestController
@RequestMapping("/admin/payment-incidents/late-payments")
@RequiredArgsConstructor
@Tag(
        name = "Admin Late Payments",
        description = "Payments captured after the reservation was cancelled, and their refunds")
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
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
    @ApiResponse(responseCode = "400", description = "ErrorDTO for a value that cannot be read. Problem details "
            + "for other invalid input",
            content = {
                    @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorDTO.class),
                            examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_RESERVATION_ID)),
                    @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(name = "Unsupported reservation type",
                                    value = UNSUPPORTED_RESERVATION_TYPE_PROBLEM))
            })
    public LatePaymentIncidentQuery.IncidentPage list(
            @Parameter(description = "Zero-based page index")
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Number of incidents per page, from 1 to 100")
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
            @Parameter(description = "Registered (ORDER) or guest (GUEST_ORDER) reservation. Omit to include both",
                    schema = @Schema(allowableValues = {"ORDER", "GUEST_ORDER"}))
            @RequestParam(required = false) EntityType reservationType,
            @Parameter(description = "Current stage of handling the incident. Omit to include all stages")
            @RequestParam(required = false) LatePaymentIncident.HandlingStatus handlingStatus,
            @Parameter(description = "Payment method. Omit to include all methods")
            @RequestParam(required = false) PaymentMethod paymentMethod,
            @Parameter(description = "Order ID within its type. Registered and guest orders can share an ID, so "
                    + "combine it with reservationType")
            @RequestParam(required = false) @Min(1) Long reservationId) {
        if (reservationType != null && reservationType != EntityType.ORDER && reservationType != EntityType.GUEST_ORDER) {
            throw new ResponseStatusException(BAD_REQUEST, "Expected ORDER or GUEST_ORDER");
        }
        return incidents.list(reservationType, reservationId, paymentMethod, handlingStatus, page, size);
    }

    @GetMapping("/{incidentId}")
    @Operation(summary = "Read the current reservation, payment and refund outcome for one capture")
    @ApiResponse(responseCode = "200", description = "Current incident outcome")
    @ApiResponse(responseCode = "400", description = "ErrorDTO for a value that cannot be read. Problem details "
            + "for other invalid input",
            content = {
                    @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorDTO.class),
                            examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_INCIDENT_ID)),
                    @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(name = "ID out of range",
                                    value = INVALID_LATE_PAYMENT_ID_PROBLEM))
            })
    @ApiResponse(responseCode = "404", description = "The requested resource does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Incident not found", value = MISSING_LATE_PAYMENT_PROBLEM)))
    public LatePaymentIncident get(
            @Parameter(description = "Late payment incident ID",
                    example = "12") @PathVariable @Min(1) long incidentId) {
        return incidents.get(incidentId);
    }

    @ApiResponse(responseCode = "200", description = "Current incident outcome", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ErrorDTO for a value that cannot be read. Problem details "
            + "for other invalid input",
            content = {
                    @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorDTO.class),
                            examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_INCIDENT_ID)),
                    @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(name = "Unexpected parameters",
                                    value = UNEXPECTED_REFUND_PARAMETERS_PROBLEM))
            })
    @ApiResponse(responseCode = "404", description = "The requested resource does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Incident not found",
                            value = MISSING_REFUNDED_LATE_PAYMENT_PROBLEM)))
    @ApiResponse(responseCode = "409", description = "The capture or refund history requires review",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Mismatched capture", value = LATE_PAYMENT_MISMATCH_PROBLEM)))
    @ApiResponse(responseCode = "502", description = "Stripe could not verify the capture",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Stripe unavailable", value = LATE_PAYMENT_NOT_VERIFIED_PROBLEM)))
    @PostMapping("/{incidentId}/refund")
    @Operation(summary = "Verify and initiate or reconcile a full refund", description =
            "Accepts no body. Repeated decisions use the same local refund. Only RESOLVED confirms full reimbursement.")
    public LatePaymentIncident refund(
            @Parameter(description = "Late payment incident ID", example = "12") @PathVariable @Min(1) long incidentId,
            Principal principal,
            HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getContentLengthLong() > 0
                || !request.getParameterMap().isEmpty() || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(BAD_REQUEST, "Unexpected refund parameters");
        }
        return refunds.refund(incidentId, principal.getName());
    }
}
