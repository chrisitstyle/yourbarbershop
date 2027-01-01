package pl.barbershopproject.barbershop.exception;

import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.auth.exception.InvalidCaptchaException;
import pl.barbershopproject.barbershop.auth.exception.InvalidEmailLoginCodeException;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.email.exception.EmailRecipientUnavailableException;
import pl.barbershopproject.barbershop.email.exception.EmailSendingException;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestNotFoundException;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.MissingPaymentException;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderModificationNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.exception.OnlinePaymentUnavailableException;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.link.exception.InvalidPaymentLinkTokenException;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;
import pl.barbershopproject.barbershop.user.exception.SelfDeletionException;
import pl.barbershopproject.barbershop.user.exception.UserDeletionNotAllowedException;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Maps business errors to {@link ErrorDTO}. Controller-specific handlers take precedence.
 * Authentication failures and request body validation keep their original response formats.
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

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ErrorDTO> handleMissingElement(NoSuchElementException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler({
            UserNotFoundException.class,
            OrderNotFoundException.class,
            GuestOrderNotFoundException.class,
            OfferNotFoundException.class,
            IdempotencyRequestNotFoundException.class,
            PaymentNotFoundException.class,
            RefundNotFoundException.class
    })
    public ResponseEntity<ErrorDTO> handleNotFound(BusinessException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(ReschedulingPolicy.Conflict.class)
    public ResponseEntity<ErrorDTO> reschedulingConflict(ReschedulingPolicy.Conflict ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorDTO(ex.getMessage(),
                HttpStatus.CONFLICT.name(), LocalDateTime.now(clock.withZone(BUSINESS_ZONE)), ex.getMessage()));
    }

    /**
     * @param exception rejection of a new online booking with insufficient lead time
     * @return HTTP 400 with a stable code independent of the configured duration and message
     */
    @ExceptionHandler(OnlinePaymentUnavailableException.class)
    public ResponseEntity<ErrorDTO> handleOnlinePaymentUnavailable(OnlinePaymentUnavailableException exception) {
        ErrorDTO error = new ErrorDTO(exception.getMessage(), HttpStatus.BAD_REQUEST.name(),
                LocalDateTime.now(clock.withZone(BUSINESS_ZONE)), "ONLINE_PAYMENT_UNAVAILABLE");
        return ResponseEntity.badRequest().body(error);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorDTO> handleInvalidArgument(IllegalArgumentException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    /** Maps rejected business inputs, including blocked recipients, to the standard error body. */
    @ExceptionHandler({
            EmailRecipientUnavailableException.class,
            InvalidOrderStatusException.class,
            InvalidCaptchaException.class,
            InvalidPasswordTokenException.class,
            InvalidPaymentLinkTokenException.class
    })
    public ResponseEntity<ErrorDTO> handleBadRequest(BusinessException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(EmailAlreadyExistsException.class)
    public ResponseEntity<ErrorDTO> handleEmailAlreadyExists(EmailAlreadyExistsException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @ExceptionHandler({InvalidEmailLoginCodeException.class, InvalidRefreshTokenException.class})
    public ResponseEntity<ErrorDTO> handleUnauthorized(BusinessException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorDTO> handleForbidden(AccessDeniedException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler(SelfDeletionException.class)
    public ResponseEntity<ErrorDTO> handleSelfDeletion(SelfDeletionException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidationExceptions(
            MethodArgumentNotValidException ex) {

        Map<String, String> errors = new HashMap<>();

        ex.getBindingResult().getFieldErrors().forEach(error ->
                errors.put(error.getField(), error.getDefaultMessage()));

        ex.getBindingResult().getGlobalErrors().forEach(error ->
                errors.put(error.getObjectName(), error.getDefaultMessage()));

        return ResponseEntity.badRequest().body(errors);
    }

    @ExceptionHandler({
            AppointmentSlotTakenException.class,
        UserDeletionNotAllowedException.class,
            IdempotencyConflictException.class,
            OrderOfferChangeNotAllowedException.class,
            OrderModificationNotAllowedException.class,
            OrderStatusChangeNotAllowedException.class,
            OrderDeletionNotAllowedException.class,
            MissingPaymentException.class,
            PaymentLinkUnavailableException.class,
            RefundAlreadyExistsException.class,
            RefundAlreadySubmittedException.class,
            RefundNotAllowedException.class
    })
    public ResponseEntity<ErrorDTO> handleConflict(BusinessException ex) {
        if (ex instanceof AppointmentSlotTakenException) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorDTO(
                    ex.getMessage(), HttpStatus.CONFLICT.name(), LocalDateTime.now(clock.withZone(BUSINESS_ZONE)),
                    "APPOINTMENT_SLOT_TAKEN"));
        }
        return createErrorResponse(ex.getMessage(), HttpStatus.CONFLICT);
    }

    /** Reports administrative mail failures without exposing provider diagnostics. */
    @ExceptionHandler(EmailSendingException.class)
    public ResponseEntity<ErrorDTO> handleEmailSending(EmailSendingException exception) {
        return createErrorResponse(exception.getMessage(), HttpStatus.BAD_GATEWAY);
    }

    @ExceptionHandler(RefundReconciliationRequiredException.class)
    public ResponseEntity<ErrorDTO> handleRefundReconciliationRequired(RefundReconciliationRequiredException exception) {
        return createErrorResponse(exception.getMessage(), HttpStatus.BAD_GATEWAY);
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
