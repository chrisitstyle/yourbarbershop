package pl.barbershopproject.barbershop.order;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.http.ApplicationHttpHeaders;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.dto.OrderCreationResponseDTO;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.validation.Violation;

import java.net.URI;
import java.util.List;
import java.util.Locale;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_SLOT_TAKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.APPOINTMENT_STALE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BEYOND_BOOKING_HORIZON;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.IDEMPOTENCY_KEY_CONFLICT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_IDEMPOTENCY_KEY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_VISIT_DATE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.ONLINE_PAYMENT_UNAVAILABLE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAID_ORDER_DELETION;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNAVAILABLE_START;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNKNOWN_ORDER_STATUS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_ORDER_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.AUTHENTICATION_REQUIRED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.CHECKOUT_FAILURE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.OFFER_NOT_FOUND;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.ORDER_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@RequestMapping("/orders")
@Tag(name = "Orders (Logged In)", description = "Booking by signed-in customers and administration of their orders")
class OrderController {

    private final OrderService orderService;
    private final OrderQueryService orderQueryService;

    /**
     * Creates a visit through December 31 of next year in Europe/Warsaw, inclusive, or replays a matching request.
     * Only new online bookings require at least the configured checkout hold before the visit starts.
     */
    @Operation(summary = "Book an appointment as a registered customer",
            description = """
                    Creates an order for the signed-in user.

                    The Idempotency-Key does not expire and applies to this operation across all users.
                    - Same key and data: returns 201 with the original order ID and checkout URL. Later changes to \
                    the order are not reflected. An unfinished online checkout is resumed. If the online payment \
                    can no longer be completed, the response is 409.
                    - Same key with different data or from another user: 409.
                    - A booking rejected before the order is saved does not use up the key.""")
    @ApiResponse(responseCode = "201", description = "Order created or replayed",
            headers = @Header(name = HttpHeaders.LOCATION, required = true, description = "URL of the order",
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
    @ApiResponse(responseCode = "401", ref = AUTHENTICATION_REQUIRED)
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
    @PostMapping
    public ResponseEntity<OrderCreationResponseDTO> addOrder(
            @Parameter(description = "Nonblank key of up to 255 characters. Repeat it only to retry the same request. "
                    + "Keys are case-insensitive. Prefer a new UUID for each booking",
                    required = true,
                    example = "88fa85f2-0569-4da0-9152-68ef69478036")
            @ValidIdempotencyKey
            @RequestHeader(ApplicationHttpHeaders.IDEMPOTENCY_KEY)
            String idempotencyKey,

            @Valid @RequestBody OrderCreationDTO order
    ) {
        OrderCreationResponseDTO response = orderService.addOrder(order, idempotencyKey);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.orderId())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    /**
     * @param orderStatus case-insensitive status, omitted or empty for an unfiltered list
     * @return registered orders matching the requested filter
     * @throws InvalidOrderStatusException if the non-empty filter is not a status name
     */
    @Operation(summary = "Get all orders",
            description = "Filters orders by status, ignoring case. Omit the filter or leave it empty to list all orders.")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved list of orders")
    @ApiResponse(responseCode = "400", description = "The status is unknown",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unknown status", value = UNKNOWN_ORDER_STATUS)))
    @AdministratorAccessDocumentation
    @GetMapping
    public List<OrderDTO> getAllOrders(
            @Parameter(description = "Order status: NOWE, ZREALIZOWANE or ANULOWANE, in any letter case. "
                    + "Omitted or empty lists all orders")
            @RequestParam(required = false) String orderStatus
    ) {
        if (orderStatus == null || orderStatus.isEmpty()) {
            return orderQueryService.getAllOrders();
        }

        return orderQueryService.getOrdersByStatus(parseOrderStatus(orderStatus));
    }

    /** Registered orders accept case variants but, unlike MVC enum binding, reject surrounding spaces. */
    private static OrderStatus parseOrderStatus(String statusText) {
        try {
            return OrderStatus.valueOf(statusText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException _) {
            throw new InvalidOrderStatusException();
        }
    }

    /**
     * @param idOrder registered order identifier
     * @return order details including its payment and booked service snapshot
     */
    @Operation(summary = "Get details of a single order by ID")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved order details")
    @ApiResponse(responseCode = "400", description = "The order ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_ORDER_ID)))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = ORDER_NOT_FOUND)
    @GetMapping("/{idOrder}")
    public OrderDTO getSingleOrder(
            @Parameter(description = "Registered order ID", example = "10") @PathVariable Long idOrder) {
        return orderQueryService.getSingleOrder(idOrder);
    }

    /** Only a changed start must fall within the current horizon. Existing later starts may be retained. */
    @Operation(summary = "Update an order")
    @ApiResponse(responseCode = "200", description = "Order successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), a changed start beyond "
            + "December 31 of next year in Europe/Warsaw or another rejected value (ErrorDTO), malformed JSON "
            + "or an unreadable date (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_VISIT_DATE),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST),
                            @ExampleObject(name = "Unreadable date", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = ORDER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The appointment slot is taken, the version is outdated, or "
            + "the current order or payment state does not allow the change",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = {
                            @ExampleObject(name = "APPOINTMENT_SLOT_TAKEN", value = APPOINTMENT_SLOT_TAKEN),
                            @ExampleObject(name = "APPOINTMENT_STALE", value = APPOINTMENT_STALE)
                    }))
    @PutMapping("/{idOrder}")
    public OrderDTO updateOrder(
            @Valid @RequestBody OrderUpdatedRequestDTO updatedOrder,
            @Parameter(description = "Registered order ID", example = "10") @PathVariable Long idOrder
    ) {
        return orderService.updateOrder(updatedOrder, idOrder);
    }

    @Operation(summary = "Delete an order")
    @ApiResponse(responseCode = "204", description = "Order successfully deleted")
    @ApiResponse(responseCode = "400", description = "The order ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_ORDER_ID)))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = ORDER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "Only unpaid reservations with payment in the salon can be "
            + "deleted",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Paid or online order", value = PAID_ORDER_DELETION)))
    @DeleteMapping("/{idOrder}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOrderById(
            @Parameter(description = "Registered order ID", example = "10") @PathVariable Long idOrder) {
        orderService.deleteOrderById(idOrder);
    }
}
