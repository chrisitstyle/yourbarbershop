package pl.barbershopproject.barbershop.order;

import org.springframework.transaction.IllegalTransactionStateException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.payment.PaymentCreationResult;
import pl.barbershopproject.barbershop.payment.exception.OnlinePaymentUnavailableException;
import pl.barbershopproject.barbershop.user.User;

/**
 * Resolves an {@code Idempotency-Key} and, when necessary, persists an order,
 * reserves its appointment slot and creates its payment within one transaction.
 */
public interface OrderCreationTransaction {

    /**
     * Books on the five-minute administrator grid and holds a shared lock on the offer.
     * The authorized caller handles idempotency and retries around the entire transaction.
     *
     * @param request offer, salon-local start and payment method
     * @param customer registered customer receiving the appointment
     * @param actorEmail administrator's email used only for the creation audit
     * @param sendConfirmation whether to request confirmation when a recipient is available
     * @return the payment and checkout data created in the caller's transaction
     * @throws IllegalTransactionStateException if there is no active transaction
     * @throws InvalidAppointmentRequestException if the start exceeds the booking horizon or violates time rules
     */
    PaymentCreationResult bookForAdmin(
            OrderCreationDTO request,
            User customer,
            String actorEmail,
            boolean sendConfirmation
    );

    /**
     * Resolves an existing idempotency request or creates a new authenticated order.
     *
     * Only new requests reserve a quarter-hour start and publish creation events.
     * Deadlock retries cover the entire transaction, including idempotency resolution.
     *
     * @param orderCreationDTO order creation data
     * @param user authenticated user creating the order
     * @param idempotencyKey client-generated key identifying the operation
     * @param requestHash SHA-256 hash of the request data
     * @return the current result of the idempotent order operation
     * @throws InvalidAppointmentRequestException if a new start exceeds the booking horizon or violates time rules
     * @throws OnlinePaymentUnavailableException if a new online booking lacks the full checkout hold
     */
    OrderCreationTransactionResult create(
            OrderCreationDTO orderCreationDTO,
            User user,
            String idempotencyKey,
            String requestHash
    );
}
