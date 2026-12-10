package pl.barbershopproject.barbershop.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutAttemptStore;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationService;
import pl.barbershopproject.barbershop.payment.stripe.webhook.StripeWebhookService.CheckoutOutcome;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/admin/checkout-incidents")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AdminCheckoutIncidentController {
    private final PaymentRepository payments;
    private final CheckoutAttemptStore attempts;
    private final CheckoutReconciliationService reconciliation;

    public record Session(@NotBlank @Pattern(regexp = "cs_[a-zA-Z0-9_]{1,250}") String sessionId) {}
    public record AbsenceEvidence(@NotBlank @Size(max = 160) String stripeSupportCase) {}

    @GetMapping
    @Operation(summary = "List unresolved Checkout incidents by intervention deadline")
    public List<PaymentRepository.CheckoutIncident> incidents(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return payments.findCheckoutIncidents(PageRequest.of(page, size));
    }

    @PostMapping("/{id}/verify-session")
    @Operation(summary = "Verify session ownership and payment in Stripe, expiring an open session after the deadline")
    public CheckoutOutcome verify(@PathVariable long id, @Valid @RequestBody Session input) {
        return reconciliation.resolveIncident(id, input.sessionId());
    }

    @PostMapping("/{id}/confirm-absence")
    @Operation(summary = "Record Stripe Support confirmation that no payable session or charge exists; minimum wait 48h")
    public void confirmAbsence(@PathVariable long id, @Valid @RequestBody AbsenceEvidence input, Principal principal) {
        attempts.confirmNoSession(id, principal.getName(), input.stripeSupportCase());
    }
}
