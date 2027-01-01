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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistoryResponseDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundResponseDTO;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_REFUND_PAGE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_REFUND_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_REFUND_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_RESERVATION_ID;

/**
 * Exposes refund history and details to administrators.
 * <p>
 * These operations are read-only and never initiate
 * new Stripe refund requests.
 */
@RestController
@RequestMapping("/admin/refunds")
@RequiredArgsConstructor
@Tag(
        name = "Admin Refunds",
        description = "Administrative access to refund history, "
                + "processing statistics, and persisted Stripe refund details")
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
public class AdminRefundController {

    private final AdminRefundQueryService adminRefundQueryService;

    @ExceptionHandler(RefundNotFoundException.class)
    public ProblemDetail refundNotFound(RefundNotFoundException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    /**
     * Returns paginated refund history with optional filters
     * and global summary statistics.
     *
     * @param refundStatus optional refund status
     * @param reservationId optional registered or guest reservation ID
     * @param page zero-based page index
     * @param size number of refunds per page
     * @return paginated refund history and statistics
     */
    @Operation(
            summary = "Get paginated refund history",
            description = """
                    Retrieves persisted Stripe refund records for
                    administrators.

                    Results can be filtered by refund status and
                    reservation identifier.

                    Reservation IDs are matched against both
                    registered customer reservations and guest
                    reservations. These reservation types use
                    separate identifier sequences.

                    Refund records are sorted by request date
                    and refund ID, newest first.

                    The response includes global summary statistics
                    for completed refunds, refunds in progress,
                    and refunds requiring administrative attention.

                    Summary statistics are not affected by the
                    selected table filters.

                    This endpoint is read-only and does not
                    initiate or retry Stripe refunds.
                    """)
    @ApiResponse(
            responseCode = "200",
            description = "Refund history retrieved successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminRefundHistoryResponseDTO.class)))
    @ApiResponse(responseCode = "400", description = "A filter or the page range has an invalid value",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "Invalid page", value = INVALID_REFUND_PAGE),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_RESERVATION_ID)
                    }))
    @GetMapping
    public ResponseEntity<AdminRefundHistoryResponseDTO> getRefundHistory(
            @Parameter(
                    description = "Optional exact refund status. "
                            + "Use one of the RefundStatus enum values.",
                    example = "FAILED")
            @RequestParam(name = "status", required = false) RefundStatus refundStatus,

            @Parameter(
                    description = "Optional reservation ID. "
                            + "Matches registered and guest reservations.",
                    example = "18",
                    schema = @Schema(type = "integer", format = "int64", minimum = "1"))
            @RequestParam(required = false) Long reservationId,

            @Parameter(
                    description = "Zero-based page index",
                    example = "0",
                    schema = @Schema(type = "integer", format = "int32", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,

            @Parameter(
                    description = "Number of refunds per page, "
                            + "between 1 and 100",
                    example = "20",
                    schema = @Schema(type = "integer", format = "int32",
                            minimum = "1", maximum = "100", defaultValue = "20"))
            @RequestParam(defaultValue = "20") int size) {
        AdminRefundHistoryResponseDTO refundHistory =
                adminRefundQueryService.getRefundHistory(refundStatus, reservationId, page, size);

        return ResponseEntity.ok(refundHistory);
    }

    /**
     * Returns the latest persisted details of a single refund.
     *
     * @param refundId local refund identifier
     * @return persisted refund details
     */
    @Operation(
            summary = "Get refund details",
            description = """
                    Retrieves the current persisted state of a
                    specific Stripe refund.

                    The response includes the associated payment,
                    Stripe refund identifier, amount, currency,
                    processing timestamps, and optional failure reason.

                    The endpoint reads the latest refund state from
                    the application database.

                    It does not initiate a refund or force a direct
                    Stripe status synchronization.
                    """)
    @ApiResponse(
            responseCode = "200",
            description = "Refund details retrieved successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminRefundResponseDTO.class)))
    @ApiResponse(responseCode = "400", description = "The refund ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_REFUND_ID)))
    @ApiResponse(responseCode = "404", description = "The requested resource does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Refund not found", value = MISSING_REFUND_PROBLEM)))
    @GetMapping("/{refundId}")
    public ResponseEntity<AdminRefundResponseDTO> getRefundDetails(
            @Parameter(description = "Local refund identifier", required = true, example = "9")
            @PathVariable Long refundId) {
        AdminRefundResponseDTO refundDetails = adminRefundQueryService.getRefundDetails(refundId);

        return ResponseEntity.ok(refundDetails);
    }
}
