package pl.barbershopproject.barbershop.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationResponse;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCustomerRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminCustomerMatchResponse;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentNotFoundException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.guestorder.GuestOrderCreationTransaction;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.order.OrderCreationTransaction;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;

import java.time.LocalDateTime;
import java.util.List;

/** Searches registered customers and creates administrator bookings under a registered idempotency key. */
@Service
@RequiredArgsConstructor
class AdminAppointmentCreationService {

    private final IdempotencyRequestManager idempotency;
    private final UserRepository users;
    private final OrderCreationTransaction orders;
    private final GuestOrderCreationTransaction guests;
    private final PaymentRepository payments;
    private final JdbcClient jdbc;

    /**
     * @param searchText name or email fragment, matched after stripping surrounding whitespace
     * @return up to ten customers with masked email addresses
     * @throws InvalidAppointmentRequestException if the stripped query contains fewer than two characters
     */
    @Transactional(readOnly = true)
    public List<AdminCustomerMatchResponse> searchCustomers(String searchText) {
        String query = searchText.strip();
        if (query.length() < 2) {
            throw new InvalidAppointmentRequestException("Invalid customer search");
        }

        return jdbc.sql("""
                SELECT id_user, CONCAT_WS(' ', firstname, lastname) AS display_name, email
                FROM `user`
                WHERE role = 'USER' AND (
                    LOCATE(:query, CONCAT_WS(' ', firstname, lastname)) > 0
                    OR LOCATE(:query, CONCAT_WS(' ', lastname, firstname)) > 0
                    OR LOCATE(:query, email) > 0
                )
                ORDER BY lastname, firstname, id_user
                LIMIT 10
                """).param("query", query).query((row, number) -> {
            String email = row.getString("email");
            int atIndex = email == null ? -1 : email.indexOf('@');
            String maskedEmail = atIndex > 0
                    ? email.substring(0, email.offsetByCodePoints(0, 1)) + "•••" + email.substring(atIndex)
                    : null;

            return new AdminCustomerMatchResponse(
                    row.getLong("id_user"), row.getString("display_name"), maskedEmail, atIndex > 0);
        }).list();
    }

    /**
     * Locks the registered request before creating an order and completing the key
     * in the same transaction. Replay loads the current appointment by payment ID.
     *
     * @param requestId idempotency request registered by {@link AdminAppointmentCommandService}
     * @param request validated booking data
     * @param adminPrincipal authenticated administrator
     * @return the current state of the new or previously created appointment
     * @throws UserNotFoundException if the registered customer does not exist or has another role
     * @throws AppointmentNotFoundException if the original booking was deleted before its replay
     */
    @Transactional
    @RetryOnDeadlock
    public AdminAppointmentCreationResponse create(
            long requestId, AdminAppointmentCreationRequestDTO request, UserPrincipal adminPrincipal) {
        Long existingPaymentId = idempotency.lockAdminAppointment(requestId);
        if (existingPaymentId != null) {
            return toCreationResponse(payments.findById(existingPaymentId)
                    .orElseThrow(AppointmentNotFoundException::new));
        }

        AdminAppointmentCustomerRequestDTO customer = request.customer();
        PaymentCreationResult booking = switch (customer.type()) {
            case REGISTERED -> {
                User user = users.findById(customer.userId()).filter(candidate -> candidate.getRole() == Role.USER)
                        .orElseThrow(() -> new UserNotFoundException("Customer not found"));
                OrderCreationDTO order = new OrderCreationDTO(request.offerId(), request.start(), PaymentMethod.GOTOWKA);
                yield orders.bookForAdmin(order, user, adminPrincipal.email(), request.sendConfirmation());
            }
            case GUEST -> {
                String email = customer.email();
                GuestOrderCreationDTO order = new GuestOrderCreationDTO(
                        customer.firstName().strip(), customer.lastName().strip(),
                        customer.phone().strip(), email == null || email.isBlank() ? null : email.strip(),
                        request.offerId(), request.start(), PaymentMethod.GOTOWKA);
                yield guests.bookForAdmin(order, adminPrincipal.email(), request.sendConfirmation());
            }
        };
        idempotency.completeAdminAppointment(requestId, booking.checkoutRequest());
        return toCreationResponse(booking.payment());
    }

    private static AdminAppointmentCreationResponse toCreationResponse(Payment payment) {
        var registered = payment.getOrder();
        var guest = payment.getGuestOrder();
        OrderUpdateTarget appointment = registered != null ? registered : guest;
        String id = registered != null ? "order:" + registered.getIdOrder() : "guest-order:" + guest.getIdGuestOrder();
        BookedOffer offer = appointment.getBookedOffer();
        LocalDateTime start = appointment.getVisitDate();
        LocalDateTime end = start.plusMinutes(offer.getDurationMinutes());

        return new AdminAppointmentCreationResponse(id, start, end, end.plusMinutes(offer.getBufferMinutes()),
                offer.getName(), offer.getPrice(), payment.getCurrency(), appointment.getOrderStatus(),
                payment.getPaymentMethod(), payment.getPaymentStatus());
    }
}
