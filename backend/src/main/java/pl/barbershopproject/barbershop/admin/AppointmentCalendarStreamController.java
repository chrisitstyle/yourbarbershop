package pl.barbershopproject.barbershop.admin;

import io.jsonwebtoken.Claims;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarStreamService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import java.util.Date;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AppointmentCalendarStreamController {

    private static final String APPOINTMENT_CHANGED_EXAMPLE = """
            event:appointment-changed
            data:{"appointmentId":"order:42","version":3,"change":"RESCHEDULED",\
            "previous":{"start":"2027-08-17T14:30:00","blockedUntil":"2027-08-17T15:15:00"},\
            "current":{"start":"2027-08-18T10:00:00","blockedUntil":"2027-08-18T10:45:00"}}
            id:3f0c2f0e-6a55-4f0b-9d3e-0b6c5b1f7a11

            """;

    private final AppointmentCalendarStreamService streams;
    private final JwtService jwt;
    private final RequestAttributeSecurityContextRepository requestContext = new RequestAttributeSecurityContextRepository();

    @Operation(summary = "Subscribe to calendar changes",
            description = """
                    Streams server-sent events that tell administrators to reload affected calendar data. Send the \
                    JWT in the Authorization header, because the browser EventSource API cannot set it.

                    - `ready`: sent first, with empty data.
                    - `heartbeat`: sent after 15 seconds without another event, with empty data.
                    - `appointment-changed`: JSON data and a unique event ID. `appointmentId` is `order:{id}` or \
                    `guest-order:{id}`. `change` is CREATED, UPDATED, RESCHEDULED, CANCELLED, DELETED or \
                    PAYMENT_CHANGED. `previous` is null for CREATED and PAYMENT_CHANGED, `current` is null for \
                    DELETED. Times are in Europe/Warsaw, without an offset.
                    - `resync`: empty data. Reload the whole calendar, because events were skipped or a user changed.

                    Missed events are not replayed, and Last-Event-ID is ignored. Reload the calendar after \
                    reconnecting. The stream ends no later than the JWT expires, or when the user is no longer \
                    an administrator.""")
    @ApiResponse(responseCode = "200", description = "Open event stream",
            headers = {
                    @Header(name = HttpHeaders.CACHE_CONTROL, required = true,
                            description = "Prevents caching and transformation of the stream",
                            schema = @Schema(type = "string", example = "no-store, no-transform")),
                    @Header(name = "X-Accel-Buffering", required = true, description = "Disables proxy buffering",
                            schema = @Schema(type = "string", example = "no"))
            },
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string"),
                    examples = {
                            @ExampleObject(name = "ready", value = "event:ready\ndata:\n\n"),
                            @ExampleObject(name = "heartbeat", value = "event:heartbeat\ndata:\n\n"),
                            @ExampleObject(name = "appointment-changed", value = APPOINTMENT_CHANGED_EXAMPLE),
                            @ExampleObject(name = "resync", value = "event:resync\ndata:\n\n")
                    }))
    @ApiResponse(responseCode = "204", description = "Live updates are disabled on this server", content = @Content)
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT", content = @Content)
    @ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content)
    @ApiResponse(responseCode = "429", description = "Limit of 5 streams per administrator or 256 per server instance "
            + "reached. The response is empty and has no Retry-After header", content = @Content)
    @GetMapping(value = "/admin/appointments/calendar/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal UserPrincipal admin,
                                             @Parameter(hidden = true)
                                             @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                             HttpServletRequest request, HttpServletResponse response) {
        if (!streams.enabled()) {
            return ResponseEntity.noContent().build();
        }

        Date expiration = jwt.extractClaim(authorization.substring("Bearer ".length()), Claims::getExpiration);
        SseEmitter emitter = streams.open(admin.userId(), expiration.toInstant());
        if (emitter == null) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }

        // Preserve the authenticated context only for this request's async completion dispatch.
        requestContext.saveContext(SecurityContextHolder.getContext(), request, response);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store, no-transform")
                .header("X-Accel-Buffering", "no").body(emitter);
    }
}
