package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutAbsenceConfirmationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutIncidentResponseDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminCheckoutSessionVerificationRequestDTO;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationService;
import pl.barbershopproject.barbershop.payment.checkout.exception.CheckoutIncidentConflictException;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService.CheckoutOutcome;
import pl.barbershopproject.barbershop.validation.Violation;

import java.security.Principal;
import java.util.List;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.CHECKOUT_NOT_VERIFIED_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_CHECKOUT_SESSION_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_INCIDENT_PAGE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_INCIDENT_PAYMENT_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_SUPPORT_CASE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_CONFLICT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_NOT_FOUND;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNEXPECTED_CHECKOUT_SESSION;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNKNOWN_CHECKOUT_SESSION_PROBLEM;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_RESERVATION_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.RESOURCE_NOT_FOUND;

/** Administrator HTTP endpoints for inspecting and resolving Checkout incidents. */
@RestController
@RequestMapping("/admin/checkout-incidents")
@RequiredArgsConstructor
@Tag(
        name = "Admin Checkout Incidents",
        description = "Online payments whose Stripe Checkout outcome needs an administrator's decision")
@SecurityRequirement(name = "bearerAuth")
@AdministratorAccessDocumentation
public class AdminCheckoutIncidentController {

    private static final String TOTAL_COUNT_HEADER = "X-Total-Count";

    private final AdminCheckoutIncidentQueryService incidentQueryService;
    private final CheckoutAttemptStore checkoutAttemptStore;
    private final CheckoutReconciliationService reconciliationService;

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
    @Operation(operationId = "incidents", summary = "List unresolved Checkout incidents by intervention deadline")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "Open incidents matching the filters",
            headers = @Header(name = TOTAL_COUNT_HEADER, description = "Total number of matching open incidents"))
    @ApiResponse(responseCode = "400", description = "A parameter cannot be read (ErrorDTO) or is out of range "
            + "(list of violations)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class}),
                    examples = {
                            @ExampleObject(name = "Value out of range", value = INVALID_INCIDENT_PAGE),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_RESERVATION_ID)
                    }))
    public List<AdminCheckoutIncidentResponseDTO> getIncidents(
            @Parameter(description = "Zero-based page index")
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Number of incidents per page, from 1 to 100")
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
            @Parameter(description = "Registered or guest order ID. Omit to include all orders")
            @RequestParam(required = false) @Min(1) Long reservationId,
            @Parameter(description = "Payment method. Omit to include all methods")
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
     * @param paymentId payment identifier
     * @return an open or previously resolved incident
     * @throws ResponseStatusException with HTTP 404 if no incident exists for this payment
     */
    @GetMapping("/{id}")
    @Operation(operationId = "detail",
            summary = "Read the current payment and reservation states for an open or previously escalated Checkout incident")
    @ApiResponse(responseCode = "200", description = "Current payment and reservation states")
    @ApiResponse(responseCode = "400", description = "A parameter cannot be read (ErrorDTO) or is out of range "
            + "(list of violations)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class}),
                    examples = {
                            @ExampleObject(name = "ID out of range", value = INVALID_INCIDENT_PAYMENT_ID),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_ID)
                    }))
    @ApiResponse(responseCode = "404", description = "The incident does not exist",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = StandardError.class),
                    examples = @ExampleObject(name = "Incident not found", value = STANDARD_NOT_FOUND)))
    public AdminCheckoutIncidentResponseDTO getIncidentDetails(
            @Parameter(description = "Payment ID of the incident (idPayment)", example = "47")
            @PathVariable("id") @Min(1) long paymentId
    ) {
        return incidentQueryService.findIncident(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * @param error failure reported by the Stripe client
     * @return HTTP 400 for an unknown session or HTTP 502 for other provider failures
     */
    @ExceptionHandler(RestClientException.class)
    public ProblemDetail stripeUnavailable(RestClientException error) {
        if (error instanceof RestClientResponseException response
                && response.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Checkout session was not found in Stripe");
        }

        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Stripe session verification unavailable");
    }

    /**
     * Verifies the supplied session against the escalated payment.
     *
     * @param paymentId payment under review
     * @param request Stripe Checkout session to verify
     * @return outcome of the verification
     * @throws ResponseStatusException with HTTP 409 if the incident is ineligible for verification
     */
    @PostMapping("/{id}/verify-session")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "UNKNOWN needs further investigation. For TERMINAL read GET /{id} for capture and reservation states.")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), a session of another "
            + "payment (ErrorDTO), malformed JSON (StandardError), or a session unknown to Stripe (problem "
            + "details)",
            content = {
                @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = INVALID_CHECKOUT_SESSION_ID),
                            @ExampleObject(name = "Session of another payment", value = UNEXPECTED_CHECKOUT_SESSION),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }),
                @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Session unknown to Stripe",
                            value = UNKNOWN_CHECKOUT_SESSION_PROBLEM))
            })
    @ApiResponse(responseCode = "404", ref = RESOURCE_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The payment has no open incident",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = StandardError.class),
                    examples = @ExampleObject(name = "No open incident", value = STANDARD_CONFLICT)))
    @ApiResponse(responseCode = "502", description = "Stripe could not verify the session",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "Stripe unavailable", value = CHECKOUT_NOT_VERIFIED_PROBLEM)))
    @Operation(operationId = "verify",
            summary = "Verify session ownership and payment in Stripe, expiring an open session after the deadline")
    public CheckoutOutcome verifySession(
            @Parameter(description = "Payment ID of the incident (idPayment)", example = "47")
            @PathVariable("id") long paymentId,
            @Valid @RequestBody AdminCheckoutSessionVerificationRequestDTO request
    ) {
        try {
            return reconciliationService.resolveIncident(paymentId, request.sessionId());
        } catch (CheckoutIncidentConflictException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
        }
    }

    /**
     * Records the administrator and the Stripe Support reference for manual closure.
     *
     * @param paymentId payment under review
     * @param request evidence of the absence of a payable session or charge
     * @param principal authenticated administrator submitting the evidence
     * @throws ResponseStatusException with HTTP 409 if manual closure is unavailable
     */
    @PostMapping("/{id}/confirm-absence")
    @Operation(operationId = "confirmAbsence",
            summary = "Confirm the absence of a payable Stripe session or charge",
            description = "Requires confirmation from Stripe Support and a minimum wait of 48 hours.")
    @ApiResponse(responseCode = "200", description = "Absence confirmed and incident closed")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), an unreadable ID "
            + "(ErrorDTO), or a missing or malformed JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_SUPPORT_CASE),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_ID),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @ApiResponse(responseCode = "404", ref = RESOURCE_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The payment does not qualify for manual closure",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = StandardError.class),
                    examples = @ExampleObject(name = "Not eligible", value = STANDARD_CONFLICT)))
    public void confirmAbsence(
            @Parameter(description = "Payment ID of the incident (idPayment)", example = "47")
            @PathVariable("id") long paymentId,
            @Valid @RequestBody AdminCheckoutAbsenceConfirmationRequestDTO request,
            Principal principal
    ) {
        try {
            checkoutAttemptStore.confirmNoSession(paymentId, principal.getName(), request.stripeSupportCase());
        } catch (CheckoutIncidentConflictException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage());
        }
    }
}
