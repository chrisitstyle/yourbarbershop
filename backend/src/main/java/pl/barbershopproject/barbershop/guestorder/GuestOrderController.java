package pl.barbershopproject.barbershop.guestorder;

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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationResponseDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.validation.Violation;

import java.net.URI;
import java.util.List;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_SLOT_TAKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_STALE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BEYOND_BOOKING_HORIZON;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.IDEMPOTENCY_KEY_CONFLICT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_IDEMPOTENCY_KEY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_VISIT_DATE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.ONLINE_PAYMENT_UNAVAILABLE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAID_ORDER_DELETION;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.REMOVED_GUEST_EMAIL;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNAVAILABLE_START;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_GUEST_ORDER_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_ORDER_STATUS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.CHECKOUT_FAILURE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.GUEST_ORDER_NOT_FOUND;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.OFFER_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@RequestMapping("/guestorders")
@Tag(name = "Guest Orders", description = "Booking without an account and administration of guest orders")
public class GuestOrderController {

    private final GuestOrderService guestOrderService;

    /**
     * Creates a visit through December 31 of next year in Europe/Warsaw, inclusive, or replays a matching request.
     * Only new online bookings require at least the configured checkout hold before the visit starts.
     */
    @Operation(summary = "Book an appointment as a guest",
            description = """
                    Creates a guest order without requiring a user account.

                    The Idempotency-Key does not expire and applies to this operation across all guests.
                    - Same key and data: returns 201 with the original order ID and checkout URL. Later changes to \
                    the order are not reflected. An unfinished online checkout is resumed. If the online payment \
                    can no longer be completed, the response is 409.
                    - Same key with different data: 409.
                    - A booking rejected before the order is saved does not use up the key.""")
    @ApiResponse(responseCode = "201", description = "Guest order created or replayed",
            headers = @Header(name = HttpHeaders.LOCATION, required = true,
                    description = "URL of the guest order, readable only by administrators",
                    schema = @Schema(type = "string", format = "uri")))
    @ApiResponse(responseCode = "400", description = "Invalid fields or key (list of violations), a start beyond "
            + "December 31 of next year in Europe/Warsaw, outside opening hours or too soon for online payment "
            + "(ErrorDTO), or a missing key, malformed JSON or an unreadable date (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid key", value = INVALID_IDEMPOTENCY_KEY),
                            @ExampleObject(name = "Unavailable start", value = UNAVAILABLE_START),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "ONLINE_PAYMENT_UNAVAILABLE", value = ONLINE_PAYMENT_UNAVAILABLE),
                            @ExampleObject(name = "Missing key", value = STANDARD_BAD_REQUEST),
                            @ExampleObject(name = "Unreadable date", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The appointment slot is taken, the key belongs to another "
            + "request, or the replayed payment is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_SLOT_TAKEN", value = APPOINTMENT_SLOT_TAKEN),
                            @ExampleObject(name = "IDEMPOTENCY_KEY_CONFLICT", value = IDEMPOTENCY_KEY_CONFLICT)
                    }))
    @ApiResponse(responseCode = "500", ref = CHECKOUT_FAILURE)
    @SecurityRequirements()
    @PostMapping
    public ResponseEntity<GuestOrderCreationResponseDTO> addGuestOrder(
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each booking",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")

            @ValidIdempotencyKey
            @RequestHeader(ApplicationHttpHeaders.IDEMPOTENCY_KEY)
            String idempotencyKey,

            @Valid
            @RequestBody
            GuestOrderCreationDTO guestOrderCreationDTO) {
        GuestOrderCreationResponseDTO addedGuestOrder = guestOrderService.addGuestOrder(
                        guestOrderCreationDTO,
                        idempotencyKey
                );

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(addedGuestOrder.guestOrderId())
                .toUri();

        return ResponseEntity.created(location).body(addedGuestOrder);
    }

    @Operation(summary = "Get all guest orders",
            description = "Administrators can filter guest orders by status using the exact enum value.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved list of guest orders")
    @ApiResponse(responseCode = "400", description = "The status is unknown",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_ORDER_STATUS)))
    @AdministratorAccessDocumentation
    @GetMapping
    public List<GuestOrderDTO> getAllGuestOrders(
            @Parameter(description = "Order status, matched exactly. Omitted or empty lists all guest orders")
            @RequestParam(required = false) OrderStatus orderStatus
    ) {
        return orderStatus != null
                ? guestOrderService.getGuestOrdersByStatus(orderStatus)
                : guestOrderService.getAllGuestOrders();
    }

    @Operation(summary = "Get guest order details by ID",
            description = "Retrieves details of a specific guest order. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved guest order details")
    @ApiResponse(responseCode = "400", description = "The guest order ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_GUEST_ORDER_ID)))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = GUEST_ORDER_NOT_FOUND)
    @GetMapping("/{idGuestOrder}")
    public GuestOrderDTO getGuestOrder(
            @Parameter(description = "Guest order ID", example = "42") @PathVariable Long idGuestOrder) {
        return guestOrderService.getGuestOrder(idGuestOrder);
    }

    /** Only a changed start must fall within the current horizon. Existing later starts may be retained. */
    @Operation(summary = "Update an existing guest order",
            description = "Administrators can update guest details, the service, the appointment time or the order status.")
    @ApiResponse(responseCode = "200", description = "Guest order successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), a changed start beyond "
            + "December 31 of next year in Europe/Warsaw or another rejected value (ErrorDTO), malformed JSON "
            + "or an unreadable date (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_VISIT_DATE),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Removed email", value = REMOVED_GUEST_EMAIL),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST),
                            @ExampleObject(name = "Unreadable date", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = GUEST_ORDER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The appointment slot is taken, the version is outdated, or "
            + "the current order or payment state does not allow the change",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_SLOT_TAKEN", value = APPOINTMENT_SLOT_TAKEN),
                            @ExampleObject(name = "APPOINTMENT_STALE", value = APPOINTMENT_STALE)
                    }))
    @PutMapping("/{idGuestOrder}")
    public GuestOrderDTO updateGuestOrder(
            @Valid @RequestBody GuestOrderUpdateRequestDTO updatedGuestOrder,
            @Parameter(description = "Guest order ID", example = "42") @PathVariable Long idGuestOrder
    ) {
        return guestOrderService.updateGuestOrder(updatedGuestOrder, idGuestOrder);
    }

    @Operation(summary = "Delete a guest order",
            description = "Deletes a guest order from the database and releases any reserved slot. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "204", description = "Guest order successfully deleted")
    @ApiResponse(responseCode = "400", description = "The guest order ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_GUEST_ORDER_ID)))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = GUEST_ORDER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "Only unpaid reservations with payment in the salon can be "
            + "deleted",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Paid or online order", value = PAID_ORDER_DELETION)))
    @DeleteMapping("/{idGuestOrder}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGuestOrderById(
            @Parameter(description = "Guest order ID", example = "42") @PathVariable Long idGuestOrder) {
        guestOrderService.deleteGuestOrderById(idGuestOrder);
    }
}
