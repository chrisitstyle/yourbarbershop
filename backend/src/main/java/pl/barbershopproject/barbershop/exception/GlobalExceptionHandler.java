package pl.barbershopproject.barbershop.exception;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Global exception handler providing consistent JSON error responses ({@link ErrorDTO}) across the API.
 * <p>
 * Replaces individual @ExceptionHandler methods in controllers.
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private final Clock clock;

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<String> handleBadCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body("Nieprawidłowy email lub hasło");
    }

    @ExceptionHandler({
            NoSuchElementException.class,
            PaymentNotFoundException.class,
            RefundNotFoundException.class
    })
    public ResponseEntity<ErrorDTO> handleNotFound(RuntimeException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorDTO> handleBadRequest(IllegalArgumentException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(EmailAlreadyExistsException.class)
    public ResponseEntity<ErrorDTO> handleEmailAlreadyExists(EmailAlreadyExistsException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @ExceptionHandler(InvalidEmailLoginCodeException.class)
    public ResponseEntity<ErrorDTO> handleInvalidEmailLoginCode(InvalidEmailLoginCodeException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler({AccessDeniedException.class, SelfDeletionException.class})
    public ResponseEntity<ErrorDTO> handleForbidden(RuntimeException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidationExceptions(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new HashMap<>();

        ex.getBindingResult().getAllErrors().forEach(error -> {
            String fieldName = ((FieldError) error).getField();
            String errorMessage = error.getDefaultMessage();
            errors.put(fieldName, errorMessage);
        });

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(errors);
    }

    @ExceptionHandler(InvalidCaptchaException.class)
    public ResponseEntity<ErrorDTO> handleInvalidCaptchaException(InvalidCaptchaException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(AppointmentSlotTakenException.class)
    public ResponseEntity<ErrorDTO> handleAppointmentSlotTaken(AppointmentSlotTakenException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.CONFLICT);
    }

    @ExceptionHandler(InvalidPasswordTokenException.class)
    public ResponseEntity<ErrorDTO> handleInvalidPasswordToken(InvalidPasswordTokenException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler({
            OrderOfferChangeNotAllowedException.class,
            OrderModificationNotAllowedException.class,
            OrderStatusChangeNotAllowedException.class,
            OrderDeletionNotAllowedException.class,
            MissingPaymentException.class
    })
    public ResponseEntity<ErrorDTO> handleOrderConflict(RuntimeException ex) {
        return createErrorResponse(
                ex.getMessage(),
                HttpStatus.CONFLICT
        );
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ErrorDTO> handleIdempotencyConflict(
            IdempotencyConflictException ex
    ) {
        return createErrorResponse(
                ex.getMessage(),
                HttpStatus.CONFLICT);
    }

    @ExceptionHandler(InvalidPaymentLinkTokenException.class)
    public ResponseEntity<ErrorDTO> handleInvalidPaymentLinkToken(
            InvalidPaymentLinkTokenException ex
    ) {
        return createErrorResponse(
                ex.getMessage(),
                HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(PaymentLinkUnavailableException.class)
    public ResponseEntity<ErrorDTO> handlePaymentLinkUnavailable(
            PaymentLinkUnavailableException ex
    ) {
        return createErrorResponse(
                ex.getMessage(),
                HttpStatus.CONFLICT);
    }

    @ExceptionHandler({
            RefundAlreadyExistsException.class,
            RefundNotAllowedException.class
    })
    public ResponseEntity<ErrorDTO> handleRefundConflict(RuntimeException ex) {
        return createErrorResponse(
                ex.getMessage(),
                HttpStatus.CONFLICT
        );
    }

    /**
     * Helper method to construct a standard {@link ResponseEntity} containing an {@link ErrorDTO}.
     *
     * @param message the error message to display to the client
     * @param status  the HTTP status to return (determines both the code and the message in the DTO)
     * @return the complete response entity ready to be returned by the handler
     */
    private ResponseEntity<ErrorDTO> createErrorResponse(String message, HttpStatus status) {
        ErrorDTO errorDTO = new ErrorDTO(
                message,
                status.name(),
                LocalDateTime.now(clock.withZone(BUSINESS_ZONE))
        );
        return new ResponseEntity<>(errorDTO, status);
    }
}