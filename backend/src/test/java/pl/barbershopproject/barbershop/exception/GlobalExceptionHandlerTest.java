package pl.barbershopproject.barbershop.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            Clock.fixed(Instant.parse("2026-07-24T22:15:00Z"), ZoneOffset.UTC));
    private final LocalDateTime warsawTime = LocalDateTime.of(2026, 7, 25, 0, 15);

    @Test
    void shouldReturnNotFoundWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleNotFound(new RefundNotFoundException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Refund not found", "NOT_FOUND", warsawTime));
    }

    @Test
    void shouldReturnRefundConflictWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleRefundConflict(new RefundAlreadyExistsException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO(
                "A refund request already exists for this payment", "CONFLICT", warsawTime));
    }
}
