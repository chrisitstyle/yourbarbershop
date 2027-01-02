package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentBookingPolicy.BookingWindow;
import pl.barbershopproject.barbershop.appointment.AppointmentTimeRules.StartGrid;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Coordinates unit changes within the transaction and locking protocol of {@link AppointmentReservation}.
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
    public void updateAdminSlots(OrderUpdateTarget order, LocalDateTime targetStart,
                                 OrderStatus targetStatus, boolean offerChanged) {
        BookingWindow bookingWindow = appointmentBookingPolicy.currentWindow();
        bookingWindow.validateStartChange(order.getVisitDate(), targetStart);

        // Payment and refund eligibility restrict moves, not edits that keep the current start.
        if (!order.getVisitDate().equals(targetStart)) {
            Payment payment = order.getPayment();
            boolean hasRefund = payment != null
                    && paymentRefundRepository.existsByPayment_IdPayment(payment.getIdPayment());
            String restriction = ReschedulingPolicy.restriction(
                    order.getOrderStatus(), order.getVisitDate(), bookingWindow.now(),
                    payment == null ? null : payment.getPaymentMethod(),
                    payment == null ? null : payment.getPaymentStatus(), hasRefund);

            if (restriction != null) {
                throw new ReschedulingPolicy.Conflict(restriction);
            }
        }

        synchronizeUnits(order, targetStart, targetStatus, offerChanged, bookingWindow.now());
    }

    private void synchronizeUnits(OrderUpdateTarget order, LocalDateTime targetStart, OrderStatus targetStatus,
                                  boolean offerChanged, LocalDateTime now) {
        if (targetStatus == OrderStatus.ANULOWANE) {
            releaseIfReserved(order);
            return;
        }

        boolean retainsReservedStart = order.getOrderStatus() != OrderStatus.ANULOWANE
                && order.getVisitDate().equals(targetStart);
        if (retainsReservedStart && !offerChanged) {
            return;
        }

        List<LocalDateTime> unitStarts = validatedUnitStarts(
                targetStart, order.getBookedOffer(), StartGrid.SLOT, now);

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
            throw new InvalidAppointmentRequestException(AppointmentTimeRules.UNAVAILABLE_START_MESSAGE);
        }

        return AppointmentTimeRules.unitStarts(start, occupiedMinutes).toList();
    }
}
