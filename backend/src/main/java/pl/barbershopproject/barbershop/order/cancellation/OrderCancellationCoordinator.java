package pl.barbershopproject.barbershop.order.cancellation;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.order.exception.OrderStatusChangeNotAllowedException;
import pl.barbershopproject.barbershop.order.policy.OrderModificationPolicy;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.payment.refund.RefundTransactionService;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadyExistsException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotAllowedException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

/**
 * Prepares administrative cancellation for both registered and guest orders.
 * The calling service owns the transaction, status change and event publication.
 */
@Component
@RequiredArgsConstructor
public class OrderCancellationCoordinator {

    private final OrderModificationPolicy orderModificationPolicy;
    private final RefundTransactionService refundTransactionService;
    private final AppointmentReservation appointmentReservation;

    /**
     * Validates cancellation, reserves any required full refund and releases the appointment.
     * The caller must hold the payment and order write locks in the current transaction.
     * The refund request is persisted here and submitted to Stripe separately after commit.
     *
     * @param order active reservation to cancel
     * @param payment payment associated with the locked order
     * @return the previous order status and the reserved refund ID, or {@code null} for the ID
     *         when no refund is required
     * @throws OrderStatusChangeNotAllowedException if the order or payment state prevents cancellation
     * @throws PaymentNotFoundException if the payment cannot be found when reserving the refund
     * @throws RefundAlreadyExistsException if a refund already exists for the payment
     * @throws RefundNotAllowedException if the payment is ineligible for a full refund
     */
    public OrderCancellationResult prepareAdminCancellation(OrderUpdateTarget order, Payment payment) {
        boolean requiresFullRefund = orderModificationPolicy.requiresFullRefundForAdminCancellation(
                order.getOrderStatus(), payment);

        Long refundId = requiresFullRefund
                ? refundTransactionService.reserveFullRefund(payment.getIdPayment()).refundId()
                : null;

        OrderStatus previousStatus = order.getOrderStatus();
        appointmentReservation.releaseIfReserved(order.getVisitDate(), previousStatus);

        return new OrderCancellationResult(refundId, previousStatus);
    }
}
