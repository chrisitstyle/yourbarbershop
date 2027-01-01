package pl.barbershopproject.barbershop.admin;

import io.jsonwebtoken.Claims;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.http.HttpHeaders;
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

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AppointmentCalendarStreamController {
    private final AppointmentCalendarStreamService streams;
    private final JwtService jwt;
    private final RequestAttributeSecurityContextRepository requestContext = new RequestAttributeSecurityContextRepository();

    @Operation(summary = "Subscribe to calendar changes",
            description = "Streams server-sent events so administrators can refresh affected dates in the calendar.")
    @GetMapping(value = "/admin/appointments/calendar/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal UserPrincipal admin,
                                             @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                             HttpServletRequest request, HttpServletResponse response) {
        if (!streams.enabled()) return ResponseEntity.noContent().build();
        var expiration = jwt.extractClaim(authorization.substring("Bearer ".length()), Claims::getExpiration);
        var emitter = streams.open(admin.userId(), expiration.toInstant());
        if (emitter == null) return ResponseEntity.status(429).build();
        // Preserve the authenticated context only for this request's async completion dispatch.
        requestContext.saveContext(SecurityContextHolder.getContext(), request, response);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store, no-transform")
                .header("X-Accel-Buffering", "no").body(emitter);
    }
}
