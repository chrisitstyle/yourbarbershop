package pl.barbershopproject.barbershop.exception;

import pl.barbershopproject.barbershop.appointment.ReschedulingPolicy;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentNotFoundException;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.auth.exception.InvalidCaptchaException;
import pl.barbershopproject.barbershop.auth.exception.InvalidEmailLoginCodeException;
import pl.barbershopproject.barbershop.auth.exception.InvalidPasswordTokenException;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.auth.exception.PasswordMismatchException;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.email.exception.EmailRecipientUnavailableException;
import pl.barbershopproject.barbershop.email.exception.EmailSendingException;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestNotFoundException;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.order.exception.MissingPaymentException;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderModificationNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderOfferChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.exception.OnlinePaymentUnavailableException;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.exception.UnsupportedPaymentAmountException;
import pl.barbershopproject.barbershop.payment.link.exception.InvalidPaymentLinkTokenException;
import pl.barbershopproject.barbershop.payment.link.exception.PaymentLinkUnavailableException;
import pl.barbershopproject.barbershop.payment.refund.exception.InvalidRefundHistoryRequestException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;
import pl.barbershopproject.barbershop.user.exception.InvalidRoleException;
import pl.barbershopproject.barbershop.user.exception.SelfDeletionException;
import pl.barbershopproject.barbershop.user.exception.UserDeletionNotAllowedException;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Maps business errors to {@link ErrorDTO}, which is sent as JSON regardless of the Accept header.
 * Controller-specific handlers take precedence.
 * Authentication failures and request body validation keep their original response formats.
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private final Clock clock;

    /**
     * Returns the same plain text for a wrong password and an unknown account. The explicit content type keeps
     * the text from being labelled as JSON, HTML or XML to match the Accept header.
     */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<String> handleBadCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body("Nieprawidłowy email lub hasło");
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ErrorDTO> handleMissingElement(NoSuchElementException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler({
            AppointmentNotFoundException.class,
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
        return createErrorResponse(ex.getMessage(), HttpStatus.CONFLICT, ex.getMessage());
    }

    /**
     * @param exception rejection of a new online booking with insufficient lead time
     * @return HTTP 400 with a stable code independent of the configured duration and message
     */
    @ExceptionHandler(OnlinePaymentUnavailableException.class)
    public ResponseEntity<ErrorDTO> handleOnlinePaymentUnavailable(OnlinePaymentUnavailableException exception) {
        return createErrorResponse(exception.getMessage(), HttpStatus.BAD_REQUEST, "ONLINE_PAYMENT_UNAVAILABLE");
    }

    /**
     * Names only the public parameter. Without this handler, Spring would select the one for the
     * {@link IllegalArgumentException} that caused the mismatch, and the client would see its technical message.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorDTO> handleParameterTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return createErrorResponse("Nieprawidłowa wartość parametru: " + exception.getName(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorDTO> handleInvalidArgument(IllegalArgumentException ex) {
        return createErrorResponse(ex.getMessage(), HttpStatus.BAD_REQUEST);
    }

    /** Maps rejected business inputs, including blocked recipients, to the standard error body. */
    @ExceptionHandler({
            EmailRecipientUnavailableException.class,
            InvalidAppointmentRequestException.class,
            InvalidOrderStatusException.class,
            InvalidOrderUpdateException.class,
            InvalidCaptchaException.class,
            InvalidPasswordTokenException.class,
            InvalidPaymentLinkTokenException.class,
            InvalidRefundHistoryRequestException.class,
            InvalidRoleException.class,
            PasswordMismatchException.class,
            PasswordTooLongException.class,
            UnsupportedPaymentAmountException.class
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
            return createErrorResponse(ex.getMessage(), HttpStatus.CONFLICT, "APPOINTMENT_SLOT_TAKEN");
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

    /** Creates an error without a machine-readable code. */
    private ResponseEntity<ErrorDTO> createErrorResponse(@Nullable String message, HttpStatus status) {
        return createErrorResponse(message, status, null);
    }

    /**
     * Creates an error that is always sent as JSON. Without an explicit content type, an Accept header that allows
     * no JSON would make Spring discard the response and report HTTP 500.
     *
     * @param message error message for the client, or null if the cause has none
     * @param status HTTP status, also named in the body
     * @param code machine-readable code, or null to omit it
     * @return response with the salon-local time of the error
     */
    private ResponseEntity<ErrorDTO> createErrorResponse(@Nullable String message, HttpStatus status,
                                                         @Nullable String code) {
        ErrorDTO error = new ErrorDTO(message, status.name(), LocalDateTime.now(clock.withZone(BUSINESS_ZONE)), code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(error);
    }
}
