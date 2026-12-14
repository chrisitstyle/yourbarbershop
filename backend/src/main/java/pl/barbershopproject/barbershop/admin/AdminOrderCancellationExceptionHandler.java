package pl.barbershopproject.barbershop.admin;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import pl.barbershopproject.barbershop.exception.BusinessException;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.payment.refund.exception.LatePaymentIncidentNotFoundException;

import java.util.NoSuchElementException;

/**
 * Maps administrative cancellation errors to appropriate HTTP responses.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {
        AdminOrderCancellationController.class,
        AdminLatePaymentController.class,
        AdminRefundController.class
})
public class AdminOrderCancellationExceptionHandler {

    @ExceptionHandler(NoSuchElementException.class)
    public ProblemDetail handleMissingElement(NoSuchElementException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler({
            OrderNotFoundException.class,
            GuestOrderNotFoundException.class,
            LatePaymentIncidentNotFoundException.class
    })
    public ProblemDetail handleReservationNotFound(BusinessException exception) {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                exception.getMessage());
    }

    @ExceptionHandler(OrderStatusChangeNotAllowedException.class)
    public ProblemDetail handleCancellationConflict(
            OrderStatusChangeNotAllowedException exception) {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                exception.getMessage());
    }
}
