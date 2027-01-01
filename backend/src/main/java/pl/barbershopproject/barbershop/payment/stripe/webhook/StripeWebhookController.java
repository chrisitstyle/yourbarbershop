package pl.barbershopproject.barbershop.payment.stripe.webhook;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundWebhookHandler;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_WEBHOOK_SIGNATURE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.UNEXPECTED_FAILURE;

@RestController
@RequiredArgsConstructor
@RequestMapping("/stripe")
@Tag(name = "Stripe Webhook", description = "Signed payment and refund events sent by Stripe")
public class StripeWebhookController {

    private final StripeWebhookSignatureVerifier signatureVerifier;
    private final StripeWebhookService stripeWebhookService;
    private final StripeRefundWebhookHandler stripeRefundWebhookHandler;

    @Operation(
            summary = "Handle Stripe webhook events",
            description = "Receives and verifies raw webhook events sent by Stripe asynchronously for payment status updates. Publicly accessible."
    )
    @ApiResponse(responseCode = "200", description = "Webhook event processed successfully",
            content = @Content(mediaType = MediaType.TEXT_PLAIN_VALUE, schema = @Schema(type = "string"),
                    examples = @ExampleObject(name = "Processed", value = "OK")))
    @ApiResponse(responseCode = "400", description = "The signature or event is invalid (ErrorDTO), or the body is "
            + "missing (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid signature", value = INVALID_WEBHOOK_SIGNATURE),
                            @ExampleObject(name = "Missing body", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @SecurityRequirements()
    @PostMapping("/webhook")
    public ResponseEntity<String> handleStripeWebhook(
            @Schema(description = "Raw JSON event exactly as signed by Stripe. A body written by hand returns 400, "
                    + "so use Stripe CLI to send test events")
            @RequestBody String payload,
            @Parameter(required = true,
                    description = "Signature of the raw payload with its timestamp (t) and digest (v1). "
                    + "A missing, invalid or expired signature returns 400")
            @RequestHeader(name = "Stripe-Signature", required = false)
            String stripeSignature
    ) {
        signatureVerifier.verify(payload, stripeSignature);

        boolean refundEventHandled = stripeRefundWebhookHandler.handleVerifiedRefundEvent(payload);

        if (!refundEventHandled) {
            stripeWebhookService.handleEvent(payload);
        }

        return ResponseEntity.ok("OK");
    }
}