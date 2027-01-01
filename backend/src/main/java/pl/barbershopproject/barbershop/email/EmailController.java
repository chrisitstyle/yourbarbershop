package pl.barbershopproject.barbershop.email;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.email.dto.EmailMessageRequestDTO;
import pl.barbershopproject.barbershop.exception.ErrorDTO;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BLOCKED_RECIPIENT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.EMAIL_NOT_CONFIRMED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_EMAIL_RECIPIENT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;

/** Accepts manual plain-text email requests from administrators. */
@RequiredArgsConstructor
@RestController
@Tag(name = "Email", description = "Messages sent manually by administrators")
public class EmailController {

    private final EmailSenderService emailSenderService;

    /**
     * Submits one message synchronously to the configured mail transport.
     *
     * @param request validated recipient, subject and plain-text body
     * @return an empty 200 response on successful submission, without a guarantee of inbox delivery
     */
    @Operation(summary = "Send a custom email",
            description = "Synchronously submits a plain-text message to one recipient. Requires ADMIN role.")
    @ApiResponse(responseCode = "200", description = "Submitted to the mail transport. Inbox delivery is not guaranteed.")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), a blocked recipient "
            + "(ErrorDTO), or malformed JSON (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = INVALID_EMAIL_RECIPIENT),
                            @ExampleObject(name = "Blocked recipient", value = BLOCKED_RECIPIENT),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "502", description = "The mail transport did not confirm submission",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Not confirmed", value = EMAIL_NOT_CONFIRMED)))
    @PostMapping("/send-email")
    public ResponseEntity<Void> sendEmail(@Valid @RequestBody EmailMessageRequestDTO request) {
        emailSenderService.sendAdminEmail(request.to(), request.subject(), request.message());
        return ResponseEntity.ok().build();
    }
}
