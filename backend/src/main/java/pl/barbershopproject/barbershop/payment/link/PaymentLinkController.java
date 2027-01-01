package pl.barbershopproject.barbershop.payment.link;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy;
import pl.barbershopproject.barbershop.payment.dto.PaymentHoldResponseDTO;
import pl.barbershopproject.barbershop.payment.dto.PaymentLinkCheckoutResponseDTO;
import pl.barbershopproject.barbershop.payment.dto.PaymentLinkStatusDTO;

import java.time.Clock;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.NO_STORE_HEADER;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_PAYMENT_LINK;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAYMENT_ALREADY_COMPLETED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.PAYMENT_NOT_FOUND;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.UNEXPECTED_FAILURE;

@RestController
@RequiredArgsConstructor
@RequestMapping("/payments/link")
@Tag(
        name = "Payment Links",
        description = "Public endpoints for continuing unpaid online payments")
public class PaymentLinkController {

    private final PaymentLinkService paymentLinkService;

    private final PaymentDeadlinePolicy paymentDeadlinePolicy;
    private final Clock clock;

    /**
     * @return a non-cacheable snapshot of the online lead time and current server instant
     */
    @Operation(summary = "Get the online booking lead time and server clock")
    @ApiResponse(responseCode = "200", description = "Current lead time and server time",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @PublicAccessDocumentation
    @SecurityRequirements()
    @GetMapping("/hold")
    public ResponseEntity<PaymentHoldResponseDTO> getHoldDuration() {
        PaymentHoldResponseDTO response = new PaymentHoldResponseDTO(
                paymentDeadlinePolicy.requiredLeadTime().toSeconds(), clock.instant());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
    }

    @Operation(summary = "Get the status of a payment link",
            description = "Returns order and payment statuses, the payment deadline and server time without starting checkout.")
    @ApiResponse(responseCode = "200", description = "Current payment link status",
            headers = @Header(name = HttpHeaders.CACHE_CONTROL, ref = NO_STORE_HEADER))
    @ApiResponse(responseCode = "400", description = "The payment link is invalid or expired",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Invalid link", value = INVALID_PAYMENT_LINK)))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = PAYMENT_NOT_FOUND)
    @SecurityRequirements()
    @GetMapping("/{token}/status")
    public ResponseEntity<PaymentLinkStatusDTO> getStatus(
            @Parameter(description = "Signed payment link token") @PathVariable String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(paymentLinkService.getStatus(token));
    }

    @Operation(
            summary = "Continue an online payment",
            description = "Verifies a signed payment link and returns an active Stripe Checkout URL.")
    @ApiResponse(
            responseCode = "200",
            description = "Payment link resolved successfully")
    @ApiResponse(responseCode = "400", description = "The payment link is invalid or expired",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Invalid link", value = INVALID_PAYMENT_LINK)))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = PAYMENT_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The payment can no longer be completed",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Already paid", value = PAYMENT_ALREADY_COMPLETED)))
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @SecurityRequirements()
    @PostMapping("/{token}/checkout")
    public ResponseEntity<PaymentLinkCheckoutResponseDTO> resolveCheckout(
            @Parameter(description = "Signed payment link token")
            @PathVariable
            String token) {
        String checkoutUrl = paymentLinkService.resolveCheckoutUrl(token);

        return ResponseEntity.ok(new PaymentLinkCheckoutResponseDTO(checkoutUrl));
    }
}
