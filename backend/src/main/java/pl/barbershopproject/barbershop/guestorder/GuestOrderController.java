package pl.barbershopproject.barbershop.guestorder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationResponseDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.net.URI;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/guestorders")
@Tag(name = "Guest Orders", description = "Management of orders and reservations created by unauthenticated guest users")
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
    @ApiResponse(responseCode = "400", description = "Invalid payload, visit after December 31 of next year in Europe/Warsaw, "
            + "or insufficient time for the configured online checkout hold (ONLINE_PAYMENT_UNAVAILABLE)")
    @ApiResponse(responseCode = "404", description = "Offer not found with the specified ID")
    @ApiResponse(responseCode = "409", description = "Conflict - Selected appointment slot is already taken, "
            + "the key conflicts with another request, or the replayed payment is unavailable")
    @SecurityRequirements()
    @PostMapping
    public ResponseEntity<GuestOrderCreationResponseDTO> addGuestOrder(
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each booking",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")

            @ValidIdempotencyKey
            @RequestHeader("Idempotency-Key")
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
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid authentication token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Access restricted to administrators")
    @GetMapping
    public List<GuestOrderDTO> getAllGuestOrders(
            @Parameter(description = "Optional order status filter, e.g., 'NOWE', 'ZREALIZOWANE', 'ANULOWANE'")
            @RequestParam(required = false) OrderStatus orderStatus
    ) {
        return orderStatus != null
                ? guestOrderService.getGuestOrdersByStatus(orderStatus)
                : guestOrderService.getAllGuestOrders();
    }

    @Operation(summary = "Get guest order details by ID",
            description = "Retrieves details of a specific guest order. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved guest order details")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid authentication token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Access restricted to administrators")
    @ApiResponse(responseCode = "404", description = "Guest order not found with the specified ID")
    @GetMapping("/{idGuestOrder}")
    public GuestOrderDTO getGuestOrder(@PathVariable Long idGuestOrder) {
        return guestOrderService.getGuestOrder(idGuestOrder);
    }

    /** Only a changed start must fall within the current horizon. Existing later starts may be retained. */
    @Operation(summary = "Update an existing guest order",
            description = "Administrators can update guest details, the service, the appointment time or the order status.")
    @ApiResponse(responseCode = "200", description = "Guest order successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid payload or changed start after December 31 of next year in Europe/Warsaw")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid authentication token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Access restricted to administrators")
    @ApiResponse(responseCode = "404", description = "Guest order or offer not found")
    @ApiResponse(responseCode = "409", description = "Conflict - Appointment slot is taken or the modification is not allowed by the current order or payment state")
    @PutMapping("/{idGuestOrder}")
    public GuestOrderDTO updateGuestOrder(
            @Valid @RequestBody GuestOrderUpdateRequestDTO updatedGuestOrder,
            @PathVariable Long idGuestOrder
    ) {
        return guestOrderService.updateGuestOrder(updatedGuestOrder, idGuestOrder);
    }

    @Operation(summary = "Delete a guest order",
            description = "Deletes a guest order from the database and releases any reserved slot. Restricted to ADMIN users.")
    @ApiResponse(responseCode = "204", description = "Guest order successfully deleted")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid authentication token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Access restricted to administrators")
    @ApiResponse(responseCode = "404", description = "Guest order not found with the specified ID")
    @DeleteMapping("/{idGuestOrder}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGuestOrderById(@PathVariable Long idGuestOrder) {
        guestOrderService.deleteGuestOrderById(idGuestOrder);
    }
}
