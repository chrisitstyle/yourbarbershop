package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.StartGrid;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Coordinates slot changes inside the caller's order transaction. Existing appointments
 * are locked by the caller (payment, then order) before the store locks their units.
 * Only a timestamp collision becomes a business conflict. Other failures propagate
 * to the transaction boundary for rollback and, where applicable, deadlock retry.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class AppointmentReservationService implements AppointmentReservation {

    private final AppointmentSlotStore appointmentSlotStore;
    private final PaymentRefundRepository paymentRefundRepository;
    private final AppointmentTimeRules appointmentTimeRules;
    private final AppointmentBookingPolicy appointmentBookingPolicy;

    @Override
    public void reserveSlot(OrderUpdateTarget order, BookingWindow bookingWindow) {
        reserveOnGrid(order, bookingWindow, StartGrid.CUSTOMER);
    }

    @Override
    public void reserveAdminSlot(OrderUpdateTarget order, BookingWindow bookingWindow) {
        reserveOnGrid(order, bookingWindow, StartGrid.SLOT);
    }

    private void reserveOnGrid(OrderUpdateTarget order, BookingWindow bookingWindow, StartGrid startGrid) {
        LocalDateTime start = order.getVisitDate();
        if (start == null) {
            throw new IllegalArgumentException("Termin wizyty jest wymagany");
        }
        bookingWindow.validateBookingDate(start.toLocalDate());
        List<LocalDateTime> unitStarts = validatedUnitStarts(
                start, order.getBookedOffer(), startGrid, bookingWindow.now());
        try {
            appointmentSlotStore.insert(AppointmentSlotOwner.of(order), unitStarts);
        } catch (AppointmentSlotStore.UnitConflict conflict) {
            throw new AppointmentSlotTakenException(start);
        }
    }

    @Override
    public void updateSlotReservation(OrderUpdateTarget order, LocalDateTime targetStart,
                                      OrderStatus targetStatus, boolean offerChanged) {
        BookingWindow bookingWindow = validatedBookingWindow(order, targetStart);
        synchronizeUnits(order, targetStart, targetStatus, offerChanged, StartGrid.CUSTOMER, bookingWindow.now());
    }

    @Override
    public void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetStart,
                                 OrderStatus targetStatus, boolean offerChanged) {
        BookingWindow bookingWindow = validatedBookingWindow(order, targetStart);
        // Payment and refund eligibility restrict moves, not edits that keep the current start.
        if (!order.getVisitDate().equals(targetStart)) {
            var payment = order.getPayment();
            boolean hasRefund = paymentRefundRepository.existsByPayment_IdPayment(payment.getIdPayment());
            String restriction = ReschedulingPolicy.restriction(
                    order.getOrderStatus(), order.getVisitDate(), bookingWindow.now(),
                    payment.getPaymentMethod(), payment.getPaymentStatus(), hasRefund);
            if (restriction != null) {
                throw new ReschedulingPolicy.Conflict(restriction);
            }
        }
        synchronizeUnits(order, targetStart, targetStatus, offerChanged, StartGrid.SLOT, bookingWindow.now());
    }

    /** Unchanged legacy starts may exceed today's horizon. Reuse this clock reading for schedule checks. */
    private BookingWindow validatedBookingWindow(OrderUpdateTarget order, LocalDateTime targetStart) {
        BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        bookingWindow.validateStartChange(order.getVisitDate(), targetStart);
        return bookingWindow;
    }

    private void synchronizeUnits(OrderUpdateTarget order, LocalDateTime targetStart, OrderStatus targetStatus,
                                  boolean offerChanged, StartGrid startGrid, LocalDateTime now) {
        if (targetStatus == OrderStatus.ANULOWANE) {
            releaseIfReserved(order);
            return;
        }
        boolean retainsReservedStart = order.getOrderStatus() != OrderStatus.ANULOWANE
                && order.getVisitDate().equals(targetStart);
        if (retainsReservedStart && !offerChanged) {
            return;
        }
        // A service change can retain a five-minute start originally assigned by an administrator.
        StartGrid effectiveStartGrid = retainsReservedStart ? StartGrid.SLOT : startGrid;
        List<LocalDateTime> unitStarts = validatedUnitStarts(
                targetStart, order.getBookedOffer(), effectiveStartGrid, now);
        try {
            appointmentSlotStore.replace(AppointmentSlotOwner.of(order), unitStarts);
        } catch (AppointmentSlotStore.UnitConflict conflict) {
            throw new AppointmentSlotTakenException(targetStart);
        }
    }

    @Override
    public void releaseIfReserved(OrderUpdateTarget order) {
        if (order.getOrderStatus() != OrderStatus.ANULOWANE) {
            appointmentSlotStore.deleteAllOwnedBy(AppointmentSlotOwner.of(order));
        }
    }

    /** Validates the complete interval and returns its chronological five-minute unit starts. */
    private List<LocalDateTime> validatedUnitStarts(LocalDateTime start, BookedOffer bookedOffer,
                                                    StartGrid startGrid, LocalDateTime now) {
        int occupiedMinutes = AppointmentTimeRules.occupiedMinutes(
                bookedOffer.getDurationMinutes(), bookedOffer.getBufferMinutes());
        if (!appointmentTimeRules.fitsSchedule(start, occupiedMinutes, now, startGrid)) {
            throw new IllegalArgumentException("Wybierz przyszły termin zgodny z siatką godzin pracy salonu");
        }
        return AppointmentTimeRules.unitStarts(start, occupiedMinutes).toList();
    }
}
