package pl.barbershopproject.barbershop.offer;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;

import java.net.URI;
import java.util.List;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_OFFER_FIELDS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_OFFER_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.OFFER_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@RequestMapping("/offers")
@Tag(name = "Offers",
        description = "Service catalogue of the salon. Reading is public, changes require an administrator")
class OfferController {

    private final OfferService offerService;

    /** Returns the created offer and its location after request validation. */
    @Operation(summary = "Add a new offer", description = "Creates a new service offer. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "201", description = "Offer successfully created",
            headers = @Header(name = HttpHeaders.LOCATION, required = true, description = "URL of the created offer",
                    schema = @Schema(type = "string", format = "uri")))
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), or a missing or malformed "
            + "JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = INVALID_OFFER_FIELDS),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @PostMapping
    public ResponseEntity<Offer> addOffer(@Valid @RequestBody OfferCreationRequestDTO creationRequest) {
        Offer savedOffer = offerService.addOffer(creationRequest);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(savedOffer.getIdOffer())
                .toUri();

        return ResponseEntity.created(location).body(savedOffer);
    }

    @Operation(summary = "Get all offers", description = "Lists the offers in the service catalog. No sign-in is required.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved list of offers")
    @PublicAccessDocumentation
    @SecurityRequirements()
    @GetMapping
    public List<Offer> getAllOffers() {
        return offerService.getAllOffers();
    }

    @Operation(summary = "Get a single offer by ID", description = "Retrieves details of a specific service offer. Publicly accessible.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved offer details")
    @ApiResponse(responseCode = "400", description = "The offer ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_OFFER_ID)))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @SecurityRequirements()
    @GetMapping("/{idOffer}")
    public Offer getSingleOffer(
            @Parameter(description = "Offer ID", example = "3") @PathVariable Long idOffer) {
        return offerService.getSingleOffer(idOffer);
    }

    /** Returns the updated catalogue entry after request validation. */
    @Operation(summary = "Update an offer", description = "Updates an existing service offer. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "200", description = "Offer successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), an unreadable ID "
            + "(ErrorDTO), or a missing or malformed JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = INVALID_OFFER_FIELDS),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_OFFER_ID),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @PutMapping("/{idOffer}")
    public Offer updateOffer(
            @Valid @RequestBody OfferUpdateRequestDTO updateRequest,
            @Parameter(description = "Offer ID", example = "3") @PathVariable Long idOffer
    ) {
        return offerService.updateOffer(updateRequest, idOffer);
    }

    @Operation(summary = "Delete an offer", description = "Deletes a service offer from the database. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "204", description = "Offer successfully deleted")
    @ApiResponse(responseCode = "400", description = "The offer ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_OFFER_ID)))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @DeleteMapping("/{idOffer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOfferById(
            @Parameter(description = "Offer ID", example = "3") @PathVariable Long idOffer) {
        offerService.deleteOfferById(idOffer);
    }
}