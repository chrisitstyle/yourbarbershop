package pl.barbershopproject.barbershop.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import pl.barbershopproject.barbershop.guestorder.GuestOrderCreationTransaction;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.order.OrderCreationTransaction;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
class AdminAppointmentCreationService {
    private final IdempotencyRequestManager idempotency;
    private final UserRepository users;
    private final OrderCreationTransaction orders;
    private final GuestOrderCreationTransaction guests;
    private final PaymentRepository payments;
    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public List<CustomerMatch> searchCustomers(String text) {
        String query = text.strip();
        if (query.length() < 2) throw new IllegalArgumentException("Invalid customer search");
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
            int at = email == null ? -1 : email.indexOf('@');
            String maskedEmail = at > 0 ? email.substring(0, email.offsetByCodePoints(0, 1)) + "•••" + email.substring(at) : null;
            return new CustomerMatch(row.getLong("id_user"), row.getString("display_name"), maskedEmail, at > 0);
        }).list();
    }

    record CustomerMatch(long id, String displayName, String maskedEmail, boolean canNotify) {}

    /**
     * Locks the registered request before creating an order and completing the key
     * in the same transaction. Replay loads the current appointment by payment ID.
     *
     * @param requestId idempotency request registered by {@link AdminAppointmentCommands}
     * @param request validated booking data
     * @param admin authenticated administrator
     * @return the current state of the new or previously created appointment
     * @throws NoSuchElementException if the registered customer or original payment is missing
     */
    @Transactional
    @RetryOnDeadlock
    public CreatedAppointment create(long requestId, AdminAppointmentCreationRequest request, UserPrincipal admin) {
        Long existingPayment = idempotency.lockAdminAppointment(requestId);
        if (existingPayment != null) {
            return response(payments.findById(existingPayment)
                    .orElseThrow(() -> new NoSuchElementException("Appointment not found")));
        }

        var customer = request.customer();
        var booking = switch (customer.type()) {
            case REGISTERED -> {
                var user = users.findById(customer.userId()).filter(candidate -> candidate.getRole() == Role.USER)
                        .orElseThrow(() -> new NoSuchElementException("Customer not found"));
                var order = new OrderCreationDTO(request.offerId(), request.start(), PaymentMethod.GOTOWKA);
                yield orders.bookForAdmin(order, user, admin.email(), request.sendConfirmation());
            }
            case GUEST -> {
                String email = customer.email();
                var order = new GuestOrderCreationDTO(customer.firstName().strip(), customer.lastName().strip(),
                        customer.phone().strip(), email == null || email.isBlank() ? null : email.strip(),
                        request.offerId(), request.start(), PaymentMethod.GOTOWKA);
                yield guests.bookForAdmin(order, admin.email(), request.sendConfirmation());
            }
        };
        idempotency.completeAdminAppointment(requestId, booking.checkoutRequest());
        return response(booking.payment());
    }

    private static CreatedAppointment response(Payment payment) {
        var registered = payment.getOrder();
        var guest = payment.getGuestOrder();
        OrderUpdateTarget appointment = registered != null ? registered : guest;
        String id = registered != null ? "order:" + registered.getIdOrder() : "guest-order:" + guest.getIdGuestOrder();
        BookedOffer offer = appointment.getBookedOffer();
        LocalDateTime start = appointment.getVisitDate();
        LocalDateTime end = start.plusMinutes(offer.getDurationMinutes());
        return new CreatedAppointment(id, start, end, end.plusMinutes(offer.getBufferMinutes()),
                offer.getName(), offer.getPrice(), payment.getCurrency(), appointment.getOrderStatus(),
                payment.getPaymentMethod(), payment.getPaymentStatus());
    }

    record CreatedAppointment(
            String id,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime start,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime end,
            @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss") LocalDateTime blockedUntil,
            String serviceName, BigDecimal bookedPrice, String currency, OrderStatus appointmentStatus,
            PaymentMethod paymentMethod, PaymentStatus paymentStatus
    ) {}
}
