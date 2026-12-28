package pl.barbershopproject.barbershop.appointment;

import pl.barbershopproject.barbershop.exception.BusinessException;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;

public final class ReschedulingPolicy {
    private ReschedulingPolicy() {}

    public static final class Conflict extends BusinessException {
        public Conflict(String code) { super(code); }
    }

    public static void checkVersion(OrderUpdateTarget order, long expected) {
        if (order.getVersion() != expected) throw new Conflict("APPOINTMENT_STALE");
    }

    static String restriction(OrderStatus status, LocalDateTime start, LocalDateTime now,
                              PaymentMethod method, PaymentStatus payment, boolean refund) {
        if (status != OrderStatus.NOWE || !start.isAfter(now)) return "APPOINTMENT_NOT_FUTURE_OR_PLANNED";
        if (refund || method == null) return "PAYMENT_NOT_ELIGIBLE";
        boolean eligible = method.isOnlinePayment() ? payment == PaymentStatus.OPLACONA
                : (method == PaymentMethod.GOTOWKA || method == PaymentMethod.KARTA_NA_MIEJSCU)
                && payment == PaymentStatus.NIE_WYMAGANA;
        return eligible ? null : "PAYMENT_NOT_ELIGIBLE";
    }
}
