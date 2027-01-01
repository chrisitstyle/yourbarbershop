package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarStreamService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;

import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentCalendarStreamControllerTest {

    @Mock
    private AppointmentCalendarStreamService streams;

    @Mock
    private JwtService jwt;

    @InjectMocks
    private AppointmentCalendarStreamController controller;

    @Test
    void disabledStreamReturnsNoContent() {
        when(streams.enabled()).thenReturn(false);
        UserPrincipal admin = new UserPrincipal(1, "admin@example.com", "", Role.ADMIN);

        ResponseEntity<SseEmitter> response = controller.stream(
                admin, "Bearer token", new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.hasBody()).isFalse();
        verifyNoInteractions(jwt);
    }

    @Test
    void connectionLimitResponseIsEmptyWithoutRetryAfter() {
        when(streams.enabled()).thenReturn(true);
        when(jwt.extractClaim(eq("token"), any())).thenReturn(Date.from(Instant.EPOCH));
        when(streams.open(1, Instant.EPOCH)).thenReturn(null);
        UserPrincipal admin = new UserPrincipal(1, "admin@example.com", "", Role.ADMIN);

        ResponseEntity<SseEmitter> response = controller.stream(
                admin, "Bearer token", new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.hasBody()).isFalse();
        assertThat(response.getHeaders().isEmpty()).isTrue();
    }
}
