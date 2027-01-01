package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.admin.dto.AdminCancellationResponseDTO;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.order.AdminCancellationResult;
import pl.barbershopproject.barbershop.order.OrderCancellationService;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_STALE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INACTIVE_GUEST_ORDER_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INACTIVE_ORDER_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_GUEST_ORDER_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_ORDER_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.REFUND_NOT_CONFIRMED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_OR_MISSING_PARAMETER;

/**
 * Exposes administrative reservation cancellation operations.
 *
 * Eligible paid online reservations trigger a full Stripe refund.
 * Reservations with on-site payment methods are cancelled without
 * creating a Stripe refund.
 */
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@Tag(
        name = "Admin Order Cancellation",
        description = "Administrative cancellation of registered and guest "
                + "reservations, including full Stripe refunds when required")
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
public class AdminOrderCancellationController {

    private static final String ORDER_CANCELLED_WITHOUT_REFUND = """
            {"reservationId":18,"reservationType":"REGISTERED","orderStatus":"ANULOWANE","refund":null}""";
    private static final String ORDER_CANCELLED_AND_REFUNDED = """
            {"reservationId":18,"reservationType":"REGISTERED","orderStatus":"ANULOWANE",\
            "refund":{"refundId":9,"stripeRefundId":"re_123456789","status":"SUCCEEDED"}}""";
    private static final String ORDER_CANCELLED_REFUND_PENDING = """
            {"reservationId":18,"reservationType":"REGISTERED","orderStatus":"ANULOWANE",\
            "refund":{"refundId":9,"stripeRefundId":"re_123456789","status":"PENDING"}}""";
    private static final String GUEST_ORDER_CANCELLED_WITHOUT_REFUND = """
            {"reservationId":42,"reservationType":"GUEST","orderStatus":"ANULOWANE","refund":null}""";
    private static final String GUEST_ORDER_CANCELLED_AND_REFUNDED = """
            {"reservationId":42,"reservationType":"GUEST","orderStatus":"ANULOWANE",\
            "refund":{"refundId":9,"stripeRefundId":"re_123456789","status":"SUCCEEDED"}}""";
    private static final String GUEST_ORDER_CANCELLED_REFUND_PENDING = """
            {"reservationId":42,"reservationType":"GUEST","orderStatus":"ANULOWANE",\
            "refund":{"refundId":9,"stripeRefundId":"re_123456789","status":"PENDING"}}""";

    private final OrderCancellationService orderCancellationService;

    /**
     * Cancels a registered customer's reservation as an administrator.
     *
     * @param orderId registered reservation identifier
     * @return cancellation result and optional refund information
     */
    @Operation(
            summary = "Cancel a registered customer reservation",
            description = """
                    Cancels an eligible registered customer reservation.

                    For paid online reservations, the backend initiates
                    a full Stripe refund and returns its current status.

                    Reservations paid on site are cancelled without
                    creating a refund.

                    The cancellation endpoint is restricted to
                    administrators. Standard order update endpoints
                    cannot be used to cancel reservations.

                    A successfully processed refund triggers a
                    best-effort email confirmation after the
                    refund transaction is committed.
                    """)
    @ApiResponse(
            responseCode = "200",
            description = "Reservation cancelled. No refund was "
                    + "required, or the refund reached a terminal "
                    + "status.",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminCancellationResponseDTO.class),
                    examples = {
                            @ExampleObject(name = "No refund required", value = ORDER_CANCELLED_WITHOUT_REFUND),
                            @ExampleObject(name = "Refund completed", value = ORDER_CANCELLED_AND_REFUNDED)
                    }))
    @ApiResponse(
            responseCode = "202",
            description = "Reservation cancelled. The refund is "
                    + "still being processed or requires "
                    + "reconciliation.",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminCancellationResponseDTO.class),
                    examples = @ExampleObject(name = "Refund in progress", value = ORDER_CANCELLED_REFUND_PENDING)))
    @ApiResponse(responseCode = "400", ref = INVALID_OR_MISSING_PARAMETER)
    @ApiResponse(responseCode = "404", description = "The requested resource does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Reservation not found", value = MISSING_ORDER_PROBLEM)))
    @ApiResponse(responseCode = "409", description = "The version is outdated or the refund is not allowed "
            + "(ErrorDTO), or the reservation or payment state does not allow cancellation (problem details)",
            content = {
                @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "APPOINTMENT_STALE", value = APPOINTMENT_STALE)),
                @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Inactive reservation", value = INACTIVE_ORDER_PROBLEM))
            })
    @ApiResponse(responseCode = "502", description = "The refund outcome could not be recorded after a concurrent "
            + "change. A regular Stripe failure returns 202 instead",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Refund not confirmed", value = REFUND_NOT_CONFIRMED)))
    @PostMapping("/orders/{orderId}/cancel")
    public ResponseEntity<AdminCancellationResponseDTO> cancelRegisteredOrder(
            @Parameter(description = "Registered reservation identifier", required = true, example = "18")
            @PathVariable Long orderId,
            @Parameter(description = "Version of the reservation read before the cancellation. "
                    + "An outdated version returns 409", example = "0")
            @RequestParam long expectedVersion) {
        AdminCancellationResult cancellationResult = orderCancellationService.cancelRegisteredOrder(orderId, expectedVersion);

        return createResponse(cancellationResult);
    }

    /**
     * Cancels a guest reservation as an administrator.
     *
     * @param guestOrderId guest reservation identifier
     * @return cancellation result and optional refund information
     */
    @Operation(
            summary = "Cancel a guest reservation",
            description = """
                    Cancels an eligible guest reservation.

                    If the reservation was paid online, the backend
                    initiates a full Stripe refund and returns its
                    current processing status.

                    On-site payment methods do not require a refund.

                    The operation requires administrator privileges
                    and cannot be replaced by a standard guest order
                    update request.

                    After a successful refund, the guest receives
                    a best-effort confirmation email.
                    """)
    @ApiResponse(
            responseCode = "200",
            description = "Guest reservation cancelled. "
                    + "No refund was required, or the refund "
                    + "reached a terminal status.",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminCancellationResponseDTO.class),
                    examples = {
                            @ExampleObject(name = "No refund required", value = GUEST_ORDER_CANCELLED_WITHOUT_REFUND),
                            @ExampleObject(name = "Refund completed", value = GUEST_ORDER_CANCELLED_AND_REFUNDED)
                    }))
    @ApiResponse(
            responseCode = "202",
            description = "Guest reservation cancelled. "
                    + "Refund processing or reconciliation "
                    + "is still in progress.",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminCancellationResponseDTO.class),
                    examples = @ExampleObject(name = "Refund in progress",
                            value = GUEST_ORDER_CANCELLED_REFUND_PENDING)))
    @ApiResponse(responseCode = "400", ref = INVALID_OR_MISSING_PARAMETER)
    @ApiResponse(responseCode = "404", description = "The requested resource does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Reservation not found", value = MISSING_GUEST_ORDER_PROBLEM)))
    @ApiResponse(responseCode = "409", description = "The version is outdated or the refund is not allowed "
            + "(ErrorDTO), or the reservation or payment state does not allow cancellation (problem details)",
            content = {
                @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "APPOINTMENT_STALE", value = APPOINTMENT_STALE)),
                @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Inactive reservation", value = INACTIVE_GUEST_ORDER_PROBLEM))
            })
    @ApiResponse(responseCode = "502", description = "The refund outcome could not be recorded after a concurrent "
            + "change. A regular Stripe failure returns 202 instead",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Refund not confirmed", value = REFUND_NOT_CONFIRMED)))
    @PostMapping("/guest-orders/{guestOrderId}/cancel")
    public ResponseEntity<AdminCancellationResponseDTO> cancelGuestOrder(
            @Parameter(description = "Guest reservation identifier", required = true, example = "42")
            @PathVariable Long guestOrderId,
            @Parameter(description = "Version of the reservation read before the cancellation. "
                    + "An outdated version returns 409", example = "0")
            @RequestParam long expectedVersion) {
        AdminCancellationResult cancellationResult = orderCancellationService.cancelGuestOrder(guestOrderId, expectedVersion);

        return createResponse(cancellationResult);
    }

    /**
     * Converts the cancellation result into an HTTP response.
     *
     * @param cancellationResult completed cancellation operation
     * @return HTTP response with cancellation and refund information
     */
    private ResponseEntity<AdminCancellationResponseDTO> createResponse(AdminCancellationResult cancellationResult) {
        HttpStatus responseStatus = resolveHttpStatus(
                cancellationResult.refundResult() == null
                        ? null
                        : cancellationResult.refundResult().refundStatus());

        return ResponseEntity.status(responseStatus)
                .body(AdminCancellationResponseDTO.from(cancellationResult));
    }

    /**
     * Resolves the response status based on the refund lifecycle.
     *
     * @param refundStatus current refund status, or null if not required
     * @return OK for absent or terminal refunds, ACCEPTED otherwise
     */
    private HttpStatus resolveHttpStatus(RefundStatus refundStatus) {
        if (refundStatus == null
                || refundStatus == RefundStatus.SUCCEEDED
                || refundStatus == RefundStatus.FAILED
                || refundStatus == RefundStatus.CANCELED) {
            return HttpStatus.OK;
        }

        return HttpStatus.ACCEPTED;
    }
}
