package pl.barbershopproject.barbershop.payment.stripe.webhook;

import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.appointment.RetryOnDeadlock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentReservation;
import pl.barbershopproject.barbershop.audit.AuditLog;
import pl.barbershopproject.barbershop.audit.AuditLogRepository;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Supplier;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripeWebhookService {

    private final ObjectMapper objectMapper;
    private final PaymentRepository paymentRepository;
    private final AppointmentReservation appointmentReservation;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final AuditLogRepository auditLogRepository;

    @RetryOnDeadlock
    @Transactional
    public void handleEvent(String payload) {
        try {
            JsonNode event = objectMapper.readTree(payload);
            String eventType = event.path("type").asString();
            JsonNode object = event.path("data").path("object");

            switch (eventType) {
                case "checkout.session.completed" -> handleCheckoutCompleted(object);
                case "checkout.session.expired" -> handleCheckoutExpired(object);
                case "payment_intent.succeeded" -> handlePaymentIntentSucceeded(object);
                case "payment_intent.payment_failed" -> handlePaymentIntentFailed(object);
                default -> {
                    // Stripe sends many events. Unsupported events are ignored.
                }
            }
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new IllegalArgumentException("Nie udało się obsłużyć webhooka Stripe", exception);
        }
    }

    private void handleCheckoutCompleted(JsonNode session) {
        resolveSession(session).ifPresent(payment -> {
            if ("paid".equals(session.path("payment_status").asString(null))) {
                settle(payment, session, "amount_total", session.path("payment_intent").asString(null));
            }
        });
    }

    private void handleCheckoutExpired(JsonNode session) {
        resolveSession(session).ifPresent(payment -> {
            if (payment.getPaymentStatus() == PaymentStatus.OCZEKUJE_NA_PLATNOSC
                    && "unpaid".equals(session.path("payment_status").asString(null))) {
                validateAmount(payment, session, "amount_total");
                verifySessionIntent(payment, session);
                expireUnpaidReservation(payment);
            }
        });
    }

    /** Caller holds the payment write lock and has affirmative evidence that Checkout cannot collect. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expireUnpaidReservation(Payment payment) {
        if (payment.getPaymentStatus() == PaymentStatus.OCZEKUJE_NA_PLATNOSC && payment.getPaidAt() == null) {
            AppointmentCalendarChangedEvent.payment(eventPublisher, payment);
            payment.setPaymentStatus(PaymentStatus.WYGASLA);
            payment.setCheckoutNextCheckAt(null);
            paymentRepository.save(payment);
            if (reservationStatus(payment) == OrderStatus.NOWE) {
                AppointmentCalendarChangedEvent.track(eventPublisher,
                        payment.getOrder() != null ? payment.getOrder() : payment.getGuestOrder(),
                        AppointmentCalendarChangedEvent.Kind.CANCELLED);
                cancelReservation(payment);
            }
        }
    }

    public enum CheckoutOutcome { OPEN, TERMINAL, UNKNOWN }

    /** Apply an authenticated Stripe GET, validating ownership before an open session can be expired. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CheckoutOutcome reconcileSession(Payment payment, String expectedSession, JsonNode session) {
        long paymentId = payment.getIdPayment();
        if (session == null || !expectedSession.equals(session.path("id").asString(null))
                || !Long.toString(paymentId).equals(session.path("metadata").path("paymentId").asString(null))
                || !"payment".equals(session.path("mode").asString(null)) || !payment.getPaymentMethod().isOnlinePayment()) {
            throw new IllegalArgumentException("Unexpected Stripe Checkout Session");
        }
        validatePaymentMethod(payment, session.path("payment_method_types"));
        validateAmount(payment, session, "amount_total");
        payment.bindVerifiedCheckoutSession(expectedSession);
        String status = session.path("status").asString("");
        String paymentStatus = session.path("payment_status").asString("");
        String intent = verifySessionIntent(payment, session);
        if ("complete".equals(status) && "paid".equals(paymentStatus)) {
            settle(payment, session, "amount_total", intent);
            return CheckoutOutcome.TERMINAL;
        }
        if (payment.getPaymentStatus() != PaymentStatus.OCZEKUJE_NA_PLATNOSC) {
            return CheckoutOutcome.TERMINAL;
        }
        if ("unpaid".equals(paymentStatus)) {
            if ("expired".equals(status)) {
                expireUnpaidReservation(payment);
                return CheckoutOutcome.TERMINAL;
            }
            if ("open".equals(status)) {
                return CheckoutOutcome.OPEN;
            }
        }
        return CheckoutOutcome.UNKNOWN;
    }

    private String verifySessionIntent(Payment payment, JsonNode session) {
        String intent = session.path("payment_intent").asString(null);
        if (intent != null || payment.getStripePaymentIntentId() != null) {
            checkStripeId(intent, "pi_", payment.getStripePaymentIntentId());
            payment.setStripePaymentIntentId(intent);
        }
        return intent;
    }

    private void handlePaymentIntentSucceeded(JsonNode intent) {
        resolveIntent(intent).ifPresent(payment -> {
            if ("succeeded".equals(intent.path("status").asString(null))) {
                settle(payment, intent, "amount_received", intent.path("id").asString(null));
            }
        });
    }

    private void settle(Payment payment, JsonNode object, String amountField, String intentId) {
        checkStripeId(intentId, "pi_", payment.getStripePaymentIntentId());
        if (payment.getPaymentStatus() == PaymentStatus.OPLACONA
                || payment.getPaymentStatus() == PaymentStatus.ZWROCONA) {
            return;
        }
        validateAmount(payment, object, amountField);
        OrderStatus orderStatus = reservationStatus(payment);
        PaymentStatus previousStatus = payment.getPaymentStatus();
        if (previousStatus != PaymentStatus.OCZEKUJE_NA_PLATNOSC && payment.getPaidAt() != null) {
            return; // A previous webhook already recorded this late capture under the payment lock.
        }

        if (previousStatus == PaymentStatus.OCZEKUJE_NA_PLATNOSC) {
            AppointmentCalendarChangedEvent.payment(eventPublisher, payment);
            payment.setPaymentStatus(PaymentStatus.OPLACONA);
        }
        payment.setStripePaymentIntentId(intentId);
        payment.setCheckoutNextCheckAt(null);
        payment.setPaidAt(LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));
        paymentRepository.save(payment);

        if (orderStatus == OrderStatus.NOWE && previousStatus == PaymentStatus.OCZEKUJE_NA_PLATNOSC) {
            publishConfirmation(payment);
        } else {
            recordCaptureForReview(payment, orderStatus, previousStatus);
        }
    }

    private void recordCaptureForReview(Payment payment, OrderStatus orderStatus, PaymentStatus previousStatus) {
        boolean registered = payment.isForOrder();
        Long reservationId = registered ? payment.getOrder().getIdOrder() : payment.getGuestOrder().getIdGuestOrder();
        String details = objectMapper.createObjectNode()
                .put("paymentId", payment.getIdPayment())
                .put("paymentIntentId", payment.getStripePaymentIntentId())
                .put("previousPaymentStatus", previousStatus.name())
                .put("orderStatus", orderStatus.name())
                .put("amount", payment.getAmount())
                .put("currency", payment.getCurrency())
                .toString();
        // This financial incident must commit or roll back with the payment.
        auditLogRepository.save(AuditLog.builder()
                .timestamp(clock.instant().atOffset(ZoneOffset.UTC))
                .actorEmail("SYSTEM")
                .action(ActionType.PAYMENT_CAPTURE_REQUIRES_REVIEW)
                .entityType(registered ? EntityType.ORDER : EntityType.GUEST_ORDER)
                .entityId(reservationId.toString())
                .details(details)
                .build());
        log.warn("Stripe capture requires review for payment {} and intent {}",
                payment.getIdPayment(), payment.getStripePaymentIntentId());
    }

    private void validateAmount(Payment payment, JsonNode object, String amountField) {
        if (!PaymentAmountConverter.isSupportedCurrency(payment.getCurrency())
                || !PaymentAmountConverter.isSupportedCurrency(object.path("currency").asString(null))) {
            throw new IllegalArgumentException("Only PLN payments can be settled");
        }
        JsonNode amount = object.path(amountField);
        long expected = PaymentAmountConverter.toMinorUnits(payment.getAmount(), payment.getCurrency());
        if (!amount.isIntegralNumber() || !amount.canConvertToLong() || expected <= 0 || amount.longValue() != expected) {
            throw new IllegalArgumentException("Stripe amount does not match the reservation");
        }
    }

    private void handlePaymentIntentFailed(JsonNode intent) {
        resolveIntent(intent).ifPresent(payment -> {
            if (payment.getPaymentStatus() == PaymentStatus.OCZEKUJE_NA_PLATNOSC) {
                validateAmount(payment, intent, "amount");
                reservationStatus(payment);
                String intentId = intent.path("id").asString(null);
                checkStripeId(intentId, "pi_", payment.getStripePaymentIntentId());
                // Checkout can retry the same intent while its session is open.
                payment.setStripePaymentIntentId(intentId);
                paymentRepository.save(payment);
            }
        });
    }

    private Optional<Payment> resolveSession(JsonNode session) {
        String sessionId = session.path("id").asString(null);
        checkStripeId(sessionId, "cs_", null);
        Optional<Payment> payment = resolveByMetadataOrId(session,
                () -> paymentRepository.findByStripeCheckoutSessionId(sessionId));
        payment.ifPresent(p -> {
            checkStripeId(sessionId, "cs_", p.getStripeCheckoutSessionId());
            if (p.getStripeCheckoutSessionId() == null) {
                p.setStripeCheckoutSessionId(sessionId);
            }
        });
        return payment;
    }

    private Optional<Payment> resolveIntent(JsonNode intent) {
        String intentId = intent.path("id").asString(null);
        checkStripeId(intentId, "pi_", null);
        return resolveByMetadataOrId(intent, () -> paymentRepository.findByStripePaymentIntentId(intentId));
    }

    private Optional<Payment> resolveByMetadataOrId(JsonNode object, Supplier<Optional<Payment>> byStripeId) {
        String id = object.path("metadata").path("paymentId").asString(null);
        Optional<Payment> payment = id == null ? byStripeId.get()
                : paymentRepository.findForUpdateByIdPayment(Long.valueOf(id));
        Optional<Payment> online = payment.filter(p -> p.getPaymentMethod().isOnlinePayment());
        online.ifPresent(p -> validatePaymentMethod(p, object.path("payment_method_types")));
        return online;
    }

    private void validatePaymentMethod(Payment payment, JsonNode types) {
        if (!types.isArray() || types.size() != 1
                || !payment.getPaymentMethod().stripeCheckoutType().equals(types.path(0).asString(null))) {
            throw new IllegalArgumentException("Stripe payment method does not match the reservation");
        }
    }

    private static void checkStripeId(String received, String prefix, String stored) {
        if (received == null || !received.startsWith(prefix) || received.length() == prefix.length()
                || (stored != null && !stored.equals(received))) {
            throw new IllegalArgumentException("Invalid or conflicting Stripe identifier");
        }
    }

    private OrderStatus reservationStatus(Payment payment) {
        if (payment.isForOrder() == payment.isForGuestOrder()) {
            throw new IllegalStateException("Payment must belong to exactly one reservation");
        }
        return payment.isForOrder() ? payment.getOrder().getOrderStatus() : payment.getGuestOrder().getOrderStatus();
    }

    /**
     * Requests confirmation after commit only when the booking has a recipient.
     * Missing contact details must not roll back settlement or its calendar change.
     *
     * @param payment newly settled payment for an active registered or guest order
     */
    private void publishConfirmation(Payment payment) {
        Order order = payment.getOrder();
        if (order != null) {
            User customer = order.getUser();
            if (customer == null || customer.getEmail() == null || customer.getEmail().isBlank()) {
                return;
            }

            eventPublisher.publishEvent(new OrderCreatedEvent(
                    customer.getEmail(),
                    customer.getFirstname(),
                    order.getVisitDate(),
                    order.getBookedOffer().getName(),
                    order.getBookedOffer().getPrice(),
                    payment.getPaymentMethod(),
                    payment.getPaymentStatus()
            ));

            return;
        }

        GuestOrder guestOrder = payment.getGuestOrder();
        if (guestOrder.getEmail() == null || guestOrder.getEmail().isBlank()) {
            return;
        }

        eventPublisher.publishEvent(new OrderCreatedEvent(
                guestOrder.getEmail(),
                guestOrder.getFirstname(),
                guestOrder.getVisitDate(),
                guestOrder.getBookedOffer().getName(),
                guestOrder.getBookedOffer().getPrice(),
                payment.getPaymentMethod(),
                payment.getPaymentStatus()
        ));
    }

    private void cancelReservation(Payment payment) {
        if (payment.getOrder() != null) {
            Order order = payment.getOrder();

            appointmentReservation.releaseIfReserved(order);
            order.setOrderStatus(OrderStatus.ANULOWANE);

            return;
        }

        GuestOrder guestOrder = payment.getGuestOrder();

        appointmentReservation.releaseIfReserved(guestOrder);
        guestOrder.setOrderStatus(OrderStatus.ANULOWANE);
    }
}
