package pl.barbershopproject.barbershop.payment.creation;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.payment.*;
import pl.barbershopproject.barbershop.payment.PaymentDeadlinePolicy.PaymentCreationContext;
import pl.barbershopproject.barbershop.payment.stripe.StripeProperties;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Creates and persists payments inside an existing order transaction.
 *
 * <p>This service does not communicate with Stripe. It only prepares
 * immutable checkout data that can be used after the database transaction
 * has been committed. The initial local deadline is copied from the validated
 * creation context even if obtaining the booking locks took time.</p>
 */
@Service
@Lazy(false)
@Transactional(propagation = Propagation.MANDATORY) // requires an already active order transaction when creating and persisting a payment
public class PaymentCreationService implements PaymentCreator {

    private final PaymentRepository paymentRepository;
    private final String currency;

    /**
     * @param paymentRepository payment persistence in the caller's transaction
     * @param stripeProperties configured settlement currency
     */
    public PaymentCreationService(
            PaymentRepository paymentRepository,
            StripeProperties stripeProperties
    ) {
        this.paymentRepository = Objects.requireNonNull(
                paymentRepository,
                "PaymentRepository nie może być null"
        );

        this.currency = stripeProperties.currency();
    }

    @Override
    public PaymentCreationResult createForOrder(Order order, PaymentCreationContext paymentContext) {
        Objects.requireNonNull(order, "Order nie może być null");

        BookedOffer bookedOffer = getRequiredBookedOffer(order.getBookedOffer());

        Payment payment = createPayment(bookedOffer, paymentContext)
                .order(order)
                .build();

        order.setPayment(payment);

        return savePayment(payment, bookedOffer.getName());
    }

    @Override
    public PaymentCreationResult createForGuestOrder(
            GuestOrder guestOrder,
            PaymentCreationContext paymentContext
    ) {
        Objects.requireNonNull(
                guestOrder,
                "GuestOrder nie może być null"
        );

        BookedOffer bookedOffer = getRequiredBookedOffer(
                guestOrder.getBookedOffer()
        );

        Payment payment = createPayment(bookedOffer, paymentContext)
                .guestOrder(guestOrder)
                .build();

        guestOrder.setPayment(payment);

        return savePayment(payment, bookedOffer.getName());
    }

    private Payment.PaymentBuilder createPayment(
            BookedOffer bookedOffer,
            PaymentCreationContext paymentContext
    ) {
        PaymentMethod paymentMethod = paymentContext.paymentMethod();

        return Payment.builder()
                .checkoutHoldUntil(paymentContext.checkoutHoldUntil())
                .checkoutNextCheckAt(paymentContext.checkoutHoldUntil())
                .paymentMethod(paymentMethod)
                .paymentStatus(initialStatus(paymentMethod))
                .stripeCheckoutIdempotencyKey(
                        createStripeCheckoutIdempotencyKey(paymentMethod)
                )
                .amount(bookedOffer.getPrice())
                .currency(currency)
                .createdAt(LocalDateTime.ofInstant(paymentContext.initiatedAt(), BUSINESS_ZONE));
    }

    private String createStripeCheckoutIdempotencyKey(PaymentMethod paymentMethod) {
        return paymentMethod.isOnlinePayment() ? UUID.randomUUID().toString() : null;
    }

    private PaymentCreationResult savePayment(
            Payment payment,
            String productName
    ) {
        Payment savedPayment = paymentRepository.saveAndFlush(payment);

        PaymentCheckoutRequest checkoutRequest = PaymentCheckoutRequest.from(savedPayment, productName);

        return new PaymentCreationResult(savedPayment, checkoutRequest);
    }

    private BookedOffer getRequiredBookedOffer(BookedOffer bookedOffer) {
        BookedOffer requiredBookedOffer = Objects.requireNonNull(bookedOffer,"BookedOffer nie może być null");

        Objects.requireNonNull(requiredBookedOffer.getName(),"Nazwa zarezerwowanej oferty nie może być null");

        Objects.requireNonNull(
                requiredBookedOffer.getPrice(),
                "Cena zarezerwowanej oferty nie może być null"
        );

        return requiredBookedOffer;
    }

    private PaymentStatus initialStatus(
            PaymentMethod paymentMethod
    ) {
        return paymentMethod.isOnlinePayment()
                ? PaymentStatus.OCZEKUJE_NA_PLATNOSC
                : PaymentStatus.NIE_WYMAGANA;
    }
}
