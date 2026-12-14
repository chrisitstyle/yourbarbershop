package pl.barbershopproject.barbershop.order.cancellation;

import pl.barbershopproject.barbershop.utils.OrderStatus;

/**
 * Outcome of cancellation preparation before the order status changes.
 *
 * @param refundId ID of the reserved refund request, or {@code null} when no refund is required.
 *                 A reservation does not imply that Stripe has issued the refund.
 * @param previousStatus order status to report in the update event
 */
public record OrderCancellationResult(
        Long refundId,
        OrderStatus previousStatus
) {
}
