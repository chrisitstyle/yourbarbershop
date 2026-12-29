package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationService;
import pl.barbershopproject.barbershop.payment.checkout.exception.CheckoutIncidentConflictException;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService.CheckoutOutcome;

import java.security.Principal;
import java.util.List;

/** Administrator HTTP endpoints for inspecting and resolving Checkout incidents. */
@RestController
@RequestMapping("/admin/checkout-incidents")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AdminCheckoutIncidentController {

    private static final String TOTAL_COUNT_HEADER = "X-Total-Count";

    private final AdminCheckoutIncidentQueryService incidentQueryService;
    private final CheckoutAttemptStore checkoutAttemptStore;
    private final CheckoutReconciliationService reconciliationService;

    public record Session(@NotBlank @Pattern(regexp = "cs_[a-zA-Z0-9_]{1,250}") String sessionId) {}
    public record AbsenceEvidence(@NotBlank @Size(max = 160) String stripeSupportCase) {}

    /**
     * Lists unresolved incidents and exposes the filtered total to browser clients.
     *
     * @param page zero-based page index
     * @param size maximum number of incidents on the page
     * @param reservationId optional order identifier
     * @param paymentMethod optional payment method filter
     * @param response receives the total number of matching open incidents
     * @return the requested page as a JSON array
     */
    @GetMapping
    @Operation(summary = "List unresolved Checkout incidents by intervention deadline")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "Open incidents matching the filters",
            headers = @Header(name = TOTAL_COUNT_HEADER, description = "Total number of matching open incidents"))
    public List<AdminCheckoutIncidentResponseDTO> incidents(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Min(1) Long reservationId,
            @RequestParam(required = false) PaymentMethod paymentMethod,
            HttpServletResponse response
    ) {
        Page<AdminCheckoutIncidentResponseDTO> incidents = incidentQueryService.findOpenIncidents(
                reservationId, paymentMethod, PageRequest.of(page, size));

        response.setHeader(TOTAL_COUNT_HEADER, Long.toString(incidents.getTotalElements()));
        response.addHeader("Access-Control-Expose-Headers", TOTAL_COUNT_HEADER);
        return incidents.getContent();
    }

    /**
     * Reads the current payment and reservation states for an escalated payment.
     *
     * @param id payment identifier
     * @return an open or previously resolved incident
     * @throws ResponseStatusException with HTTP 404 if no incident exists for this payment
     */
    @GetMapping("/{id}")
    @Operation(summary = "Read the current payment and reservation states for an open or previously escalated Checkout incident")
    public AdminCheckoutIncidentResponseDTO detail(@PathVariable @Min(1) long id) {
        return incidentQueryService.findIncident(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(RestClientException.class)
    public ProblemDetail stripeUnavailable(RestClientException error) {
        if (error instanceof RestClientResponseException response && response.getStatusCode().value() == 404) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Checkout session was not found in Stripe");
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Stripe session verification unavailable");
    }

    @PostMapping("/{id}/verify-session")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "UNKNOWN needs further investigation. For TERMINAL read GET /{id} for capture and reservation states.")
    @ApiResponse(responseCode = "400", description = "Invalid, missing or mismatched Stripe session")
    @ApiResponse(responseCode = "409", description = "Payment is not an eligible open incident")
    @ApiResponse(responseCode = "502", description = "Could not verify session with Stripe")
    @Operation(summary = "Verify session ownership and payment in Stripe, expiring an open session after the deadline")
    public CheckoutOutcome verify(@PathVariable long id, @Valid @RequestBody Session input) {
        try {
            return reconciliationService.resolveIncident(id, input.sessionId());
        } catch (CheckoutIncidentConflictException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
        }
    }

    @PostMapping("/{id}/confirm-absence")
    @Operation(summary = "Record Stripe Support confirmation that no payable session or charge exists; minimum wait 48h")
    public void confirmAbsence(@PathVariable long id, @Valid @RequestBody AbsenceEvidence input, Principal principal) {
        try {
            checkoutAttemptStore.confirmNoSession(id, principal.getName(), input.stripeSupportCase());
        } catch (CheckoutIncidentConflictException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
        }
    }
}
