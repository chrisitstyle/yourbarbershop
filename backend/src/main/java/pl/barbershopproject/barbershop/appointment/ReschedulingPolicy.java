package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.exception.BusinessException;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

/**
 * Checks the existing appointment's version and eligibility for rescheduling.
 * The booking horizon, opening hours and occupancy of the proposed start are checked separately.
 */
public final class ReschedulingPolicy {

    private ReschedulingPolicy() {
    }

    /** Refusal whose message is also the code returned to the caller. */
    public static final class Conflict extends BusinessException {

        /**
         * Preserves the refusal code as the exception message used by the API.
         *
         * @param code stable version or eligibility error code
         */
        public Conflict(String code) {
            super(code);
        }
    }

    /**
     * Checks the version supplied by the administrator against the current order.
     * This comparison neither acquires a lock nor increments the version.
     *
     * @param order registered or guest order loaded for the change
     * @param expectedVersion version observed by the caller
     * @throws Conflict with {@code APPOINTMENT_STALE} if the versions differ
     */
    public static void checkVersion(OrderUpdateTarget order, long expectedVersion) {
        if (order.getVersion() != expectedVersion) {
            throw new Conflict("APPOINTMENT_STALE");
        }
    }

    /**
     * Only future planned visits can move. Online payments must be paid, while cash
     * and in-salon card payments must require no advance payment.
     *
     * @param status current order status
     * @param start original salon-local start
     * @param now salon-local reference time
     * @param paymentMethod payment method, or null if missing
     * @param paymentStatus payment status, or null if missing
     * @param hasRefund whether any refund record exists, regardless of its status
     * @return {@code APPOINTMENT_NOT_FUTURE_OR_PLANNED} unless the order is {@code NOWE}
     *         and starts strictly after now. Otherwise {@code PAYMENT_NOT_ELIGIBLE} for a refund,
     *         missing or ineligible payment, or {@code null} if eligible
     */
    static String restriction(OrderStatus status, LocalDateTime start, LocalDateTime now,
                              PaymentMethod paymentMethod, PaymentStatus paymentStatus, boolean hasRefund) {
        if (status != OrderStatus.NOWE || !start.isAfter(now)) {
            return "APPOINTMENT_NOT_FUTURE_OR_PLANNED";
        }

        if (hasRefund || paymentMethod == null) {
            return "PAYMENT_NOT_ELIGIBLE";
        }

        boolean eligible = paymentMethod.isOnlinePayment()
                ? paymentStatus == PaymentStatus.OPLACONA
                : (paymentMethod == PaymentMethod.GOTOWKA || paymentMethod == PaymentMethod.KARTA_NA_MIEJSCU)
                        && paymentStatus == PaymentStatus.NIE_WYMAGANA;

        return eligible ? null : "PAYMENT_NOT_ELIGIBLE";
    }
}
