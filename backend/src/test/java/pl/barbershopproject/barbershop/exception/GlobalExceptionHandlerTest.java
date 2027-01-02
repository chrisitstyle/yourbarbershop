package pl.barbershopproject.barbershop.exception;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentNotFoundException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.auth.exception.PasswordMismatchException;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderUpdateException;
import pl.barbershopproject.barbershop.payment.exception.UnsupportedPaymentAmountException;
import pl.barbershopproject.barbershop.payment.refund.exception.InvalidRefundHistoryRequestException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            Clock.fixed(Instant.parse("2026-07-24T22:15:00Z"), ZoneOffset.UTC));
    private final LocalDateTime warsawTime = LocalDateTime.of(2026, 7, 25, 0, 15);

    @Test
    void unexpectedInternalErrorsAreNotMappedToBusinessResponses() {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        assertThat(resolver.resolveMethod(new IllegalStateException("Internal Stripe details"))).isNull();
        assertThat(resolver.resolveMethod(new RuntimeException("Database failure"))).isNull();
    }

    /** The cause has its own handler, which would disclose the technical message. */
    @Test
    void parameterTypeMismatchNamesTheParameterInsteadOfReportingItsCause() throws NoSuchMethodException {
        MethodArgumentTypeMismatchException mismatch = new MethodArgumentTypeMismatchException("abc", Long.class,
                "idOffer", new MethodParameter(Long.class.getMethod("parseLong", String.class), 0),
                new NumberFormatException("For input string: \"abc\""));

        ResponseEntity<ErrorDTO> response = handler.handleParameterTypeMismatch(mismatch);

        assertThat(new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class).resolveMethod(mismatch))
                .isEqualTo(GlobalExceptionHandler.class.getMethod("handleParameterTypeMismatch",
                        MethodArgumentTypeMismatchException.class));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO(
                "Nieprawidłowa wartość parametru: idOffer", "BAD_REQUEST", warsawTime));
    }

    @Test
    void appointmentErrorsUseTheBusinessHandlersInsteadOfTheGeneralOnes() throws NoSuchMethodException {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        assertThat(resolver.resolveMethod(new InvalidAppointmentRequestException("Invalid range")))
                .isEqualTo(GlobalExceptionHandler.class.getMethod("handleBadRequest", BusinessException.class));
        assertThat(resolver.resolveMethod(new AppointmentNotFoundException()))
                .isEqualTo(GlobalExceptionHandler.class.getMethod("handleNotFound", BusinessException.class));
    }

    @Test
    void orderAndPaymentErrorsUseTheBusinessHandlerInsteadOfTheGeneralOne() throws NoSuchMethodException {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);
        Method badRequestHandler = GlobalExceptionHandler.class.getMethod("handleBadRequest", BusinessException.class);

        assertThat(List.of(new InvalidOrderUpdateException("Offer ID is required"),
                new UnsupportedPaymentAmountException("Unsupported amount"),
                new InvalidRefundHistoryRequestException("Invalid page")))
                .allSatisfy(exception -> {
                    assertThat(resolver.resolveMethod(exception)).isEqualTo(badRequestHandler);
                    ResponseEntity<ErrorDTO> response = handler.handleBadRequest(exception);
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(response.getBody()).isEqualTo(
                            new ErrorDTO(exception.getMessage(), "BAD_REQUEST", warsawTime));
                });
    }

    @Test
    void passwordErrorsUseTheBusinessHandlerInsteadOfTheGeneralOne() throws NoSuchMethodException {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);
        Method badRequestHandler = GlobalExceptionHandler.class.getMethod("handleBadRequest", BusinessException.class);

        assertThat(List.of(new PasswordMismatchException(), new PasswordTooLongException()))
                .allSatisfy(exception -> {
                    assertThat(resolver.resolveMethod(exception)).isEqualTo(badRequestHandler);
                    assertThat(handler.handleBadRequest(exception).getBody()).isEqualTo(
                            new ErrorDTO(exception.getMessage(), "BAD_REQUEST", warsawTime));
                });
    }

    /** Hibernate wraps the exception if a query creates the Checkout data from a stored payment. */
    @Test
    void unsupportedStoredAmountIsRecognizedInsideAPersistenceException() {
        RuntimeException persistenceFailure = new IllegalStateException("Error instantiating class",
                new UnsupportedPaymentAmountException("Unsupported amount"));

        Method selectedHandler = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class)
                .resolveMethodByThrowable(persistenceFailure);

        assertThat(selectedHandler).isNotNull().extracting(Method::getName).isEqualTo("handleBadRequest");
    }

    @Test
    void shouldReturnInvalidAppointmentRequestWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleBadRequest(
                new InvalidAppointmentRequestException("Invalid range"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Invalid range", "BAD_REQUEST", warsawTime));
    }

    @Test
    void shouldReturnMissingAppointmentWithAControlledMessage() {
        ResponseEntity<ErrorDTO> response = handler.handleNotFound(new AppointmentNotFoundException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Appointment not found", "NOT_FOUND", warsawTime));
    }

    @Test
    void shouldReturnNotFoundWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleNotFound(new RefundNotFoundException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Refund not found", "NOT_FOUND", warsawTime));
    }

    @Test
    void shouldReturnInvalidRefreshTokenWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleUnauthorized(
                new InvalidRefreshTokenException("Invalid refresh token"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Invalid refresh token", "UNAUTHORIZED", warsawTime));
    }

    @Test
    void shouldReturnAlreadySubmittedRefundWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleConflict(new RefundAlreadySubmittedException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO("Refund has already been submitted", "CONFLICT", warsawTime));
    }

    @Test
    void shouldReturnReconciliationMessageWithoutTechnicalCause() {
        ResponseEntity<ErrorDTO> response = handler.handleRefundReconciliationRequired(
                new RefundReconciliationRequiredException(new IllegalStateException("Internal Stripe details")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO(
                "Refund outcome requires verification with Stripe", "BAD_GATEWAY", warsawTime));
    }

    @Test
    void shouldReturnRefundConflictWithLocalTimestamp() {
        ResponseEntity<ErrorDTO> response = handler.handleConflict(new RefundAlreadyExistsException());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isEqualTo(new ErrorDTO(
                "A refund request already exists for this payment", "CONFLICT", warsawTime));
    }
}
