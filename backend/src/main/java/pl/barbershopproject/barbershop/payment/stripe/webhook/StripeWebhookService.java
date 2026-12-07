package pl.barbershopproject.barbershop.payment.stripe.webhook;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentAvailabilityService;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.event.OrderCreatedEvent;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentAmountConverter;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@Service
@RequiredArgsConstructor
public class StripeWebhookService {

    private final ObjectMapper objectMapper;
    private final PaymentRepository paymentRepository;
    private final AppointmentAvailabilityService appointmentAvailabilityService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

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
        } catch (Exception exception) {
            throw new IllegalArgumentException("Nie udało się obsłużyć webhooka Stripe", exception);
        }
    }

    private void handleCheckoutCompleted(JsonNode session) {
        Optional<Payment> optionalPayment = resolvePaymentFromCheckoutSession(session);

        optionalPayment.ifPresent(payment -> {
            if (isPaymentAlreadySettled(payment)) {
                return;
            }

            validateSettlementCurrency(payment, session);
            String paymentIntentId = session.path("payment_intent").asString(null);

            payment.setPaymentStatus(PaymentStatus.OPLACONA);
            payment.setStripePaymentIntentId(paymentIntentId);
            payment.setPaidAt(LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));

            paymentRepository.save(payment);

            publishConfirmation(payment);
        });
    }

    private void handleCheckoutExpired(JsonNode session) {
        Optional<Payment> optionalPayment = resolvePaymentFromCheckoutSession(session);

        optionalPayment.ifPresent(payment -> {
            if (isPaymentAlreadySettled(payment)) {
                return;
            }

            payment.setPaymentStatus(PaymentStatus.WYGASLA);
            paymentRepository.save(payment);

            cancelReservation(payment);
        });
    }

    private void handlePaymentIntentSucceeded(JsonNode paymentIntent) {
        Optional<Payment> optionalPayment = resolvePaymentFromPaymentIntent(paymentIntent);

        optionalPayment.ifPresent(payment -> {
            if (isPaymentAlreadySettled(payment)) {
                return;
            }

            validateSettlementCurrency(payment, paymentIntent);
            String paymentIntentId = paymentIntent.path("id").asString(null);

            payment.setPaymentStatus(PaymentStatus.OPLACONA);
            payment.setStripePaymentIntentId(paymentIntentId);
            payment.setPaidAt(LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));

            paymentRepository.save(payment);

            publishConfirmation(payment);
        });
    }

    private void validateSettlementCurrency(Payment payment, JsonNode stripeObject) {
        JsonNode currency = stripeObject.path("currency");
        if (!PaymentAmountConverter.isSupportedCurrency(payment.getCurrency())
                || (!currency.isMissingNode() && !PaymentAmountConverter.isSupportedCurrency(currency.asString(null)))) {
            throw new IllegalArgumentException("Only PLN payments can be settled");
        }
    }

    private void handlePaymentIntentFailed(JsonNode paymentIntent) {
        Optional<Payment> optionalPayment = resolvePaymentFromPaymentIntent(paymentIntent);

        optionalPayment.ifPresent(payment -> {
            if (isPaymentAlreadySettled(payment)) {
                return;
            }

            String paymentIntentId = paymentIntent.path("id").asString(null);

            payment.setStripePaymentIntentId(paymentIntentId);

            paymentRepository.save(payment);
        });
    }


    private Optional<Payment> resolvePaymentFromCheckoutSession(JsonNode session) {
        String sessionId = session.path("id").asString(null);

        if (sessionId != null && !sessionId.isBlank()) {
            Optional<Payment> paymentBySessionId = paymentRepository.findByStripeCheckoutSessionId(sessionId);

            if (paymentBySessionId.isPresent()) {
                return paymentBySessionId;
            }
        }

        return resolvePaymentFromMetadata(session);
    }

    private Optional<Payment> resolvePaymentFromPaymentIntent(JsonNode paymentIntent) {
        Optional<Payment> paymentByMetadata = resolvePaymentFromMetadata(paymentIntent);

        if (paymentByMetadata.isPresent()) {
            return paymentByMetadata;
        }

        String paymentIntentId = paymentIntent.path("id").asString(null);

        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            return Optional.empty();
        }

        return paymentRepository.findByStripePaymentIntentId(paymentIntentId);
    }

    private Optional<Payment> resolvePaymentFromMetadata(JsonNode object) {
        String paymentId = object.path("metadata").path("paymentId").asString(null);

        if (paymentId == null || paymentId.isBlank()) {
            return Optional.empty();
        }

        try {
            return paymentRepository.findById(Long.valueOf(paymentId));
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }

    private void publishConfirmation(Payment payment) {
        if (payment.getOrder() != null) {
            Order order = payment.getOrder();

            eventPublisher.publishEvent(new OrderCreatedEvent(
                    order.getUser().getEmail(),
                    order.getUser().getFirstname(),
                    order.getVisitDate(),
                    order.getOffer().getKind(),
                    order.getOffer().getCost(),
                    order.getPayment().getPaymentMethod(),
                    order.getPayment().getPaymentStatus()
            ));

            return;
        }

        GuestOrder guestOrder = payment.getGuestOrder();

        eventPublisher.publishEvent(new OrderCreatedEvent(
                guestOrder.getEmail(),
                guestOrder.getFirstname(),
                guestOrder.getVisitDate(),
                guestOrder.getOffer().getKind(),
                guestOrder.getOffer().getCost(),
                guestOrder.getPayment().getPaymentMethod(),
                guestOrder.getPayment().getPaymentStatus()
        ));
    }

    private void cancelReservation(Payment payment) {
        if (payment.getOrder() != null) {
            Order order = payment.getOrder();

            appointmentAvailabilityService.releaseIfReserved(order.getVisitDate(), order.getOrderStatus());
            order.setOrderStatus(OrderStatus.ANULOWANE);

            return;
        }

        GuestOrder guestOrder = payment.getGuestOrder();

        appointmentAvailabilityService.releaseIfReserved(guestOrder.getVisitDate(), guestOrder.getOrderStatus());
        guestOrder.setOrderStatus(OrderStatus.ANULOWANE);
    }

    /**
     * Prevents delayed payment events from overwriting settled states.
     */
    private boolean isPaymentAlreadySettled(Payment payment) {
        return payment.getPaymentStatus() == PaymentStatus.OPLACONA
                || payment.getPaymentStatus() == PaymentStatus.ZWROCONA;
    }
}
