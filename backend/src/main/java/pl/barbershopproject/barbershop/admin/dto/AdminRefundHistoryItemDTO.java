
package pl.barbershopproject.barbershop.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.AdminCancellationResult.ReservationType;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefund;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository.RefundHistoryRow;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Represents a single refund entry in the administrator's refund history.
 */
@Schema(
        name = "AdminRefundHistoryItem",
        description = "A refund history record with its associated "
                + "reservation, payment, amount, and processing status",
        requiredProperties = {
                "refundId", "paymentId", "reservationId", "reservationType", "amount", "currency", "status",
                "requestedAt", "completedAt", "lateCaptureIncidentId"
        })
public record AdminRefundHistoryItemDTO(

        @Schema(description = "Local refund identifier", example = "9")
        Long refundId,

        @Schema(description = "Associated payment identifier", example = "47")
        Long paymentId,

        @Schema(description = "Identifier of the registered or guest reservation", example = "18")
        Long reservationId,

        @Schema(description = "Reservation type. Registered and guest "
                        + "reservations use separate ID sequences",
                example = "REGISTERED")
        ReservationType reservationType,

        @Schema(description = "Refund amount in major currency units", example = "65.00")
        BigDecimal amount,

        @Schema(description = "ISO 4217 currency code", example = "PLN")
        String currency,

        @Schema(description = "Current refund lifecycle status", example = "SUCCEEDED")
        RefundStatus status,

        @Schema(description = "Timestamp when the refund was requested", example = "2027-11-05T14:30:00Z")
        Instant requestedAt,

        @Schema(description = "Timestamp when a terminal refund outcome "
                        + "was recorded. May be null",
                example = "2027-11-05T14:31:00Z",
                nullable = true)
        Instant completedAt,
        @Schema(description = "Original late capture incident, when applicable", example = "12", nullable = true)
        Long lateCaptureIncidentId
) {

    /**
     * Maps a persisted refund to an administrative history entry.
     *
     * @param refund persisted payment refund
     * @return refund entry with its associated reservation
     */
    public static AdminRefundHistoryItemDTO from(PaymentRefund refund) {
        Payment payment = refund.getPayment();

        Order registeredOrder = payment.getOrder();
        GuestOrder guestOrder = payment.getGuestOrder();

        ReservationType reservationType = reservationType(registeredOrder != null, guestOrder != null);

        Long reservationId = registeredOrder != null
                ? registeredOrder.getIdOrder()
                : guestOrder.getIdGuestOrder();

        return new AdminRefundHistoryItemDTO(
                refund.getIdPaymentRefund(),
                payment.getIdPayment(),
                reservationId,
                reservationType,
                refund.getAmount(),
                refund.getCurrency(),
                refund.getRefundStatus(),
                refund.getRequestedAt(),
                refund.getCompletedAt(), refund.getLateCaptureId());
    }

    /** Maps the history projection without dereferencing a payment or reservation entity. */
    public static AdminRefundHistoryItemDTO fromHistoryRow(RefundHistoryRow row) {
        Long orderId = row.getOrderId();
        Long guestOrderId = row.getGuestOrderId();
        ReservationType type = reservationType(orderId != null, guestOrderId != null);
        return new AdminRefundHistoryItemDTO(
                row.getRefundId(), row.getPaymentId(), orderId != null ? orderId : guestOrderId, type,
                row.getAmount(), row.getCurrency(), row.getStatus(), row.getRequestedAt(),
                row.getCompletedAt(), row.getLateCaptureIncidentId());
    }

    private static ReservationType reservationType(boolean registered, boolean guest) {
        if (registered == guest) {
            throw new IllegalStateException("Refund payment must belong to exactly one reservation");
        }
        return registered ? ReservationType.REGISTERED : ReservationType.GUEST;
    }
}
