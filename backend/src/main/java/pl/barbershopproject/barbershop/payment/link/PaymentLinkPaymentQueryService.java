package pl.barbershopproject.barbershop.payment.link;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.PaymentRepository;

import java.util.NoSuchElementException;
import java.util.Objects;

/** Reads the current payment and reservation in one query, independent of the web request's entity cache. */
@Service
@RequiredArgsConstructor
public class PaymentLinkPaymentQueryService {

    private static final String PAYMENT_NOT_FOUND_MESSAGE = "Nie znaleziono płatności o ID: ";

    private final PaymentRepository paymentRepository;

    @Transactional(readOnly = true)
    public PaymentLinkPaymentData getPayment(Long paymentId) {
        Objects.requireNonNull(
                paymentId,
                "Payment ID nie może być null");

        return paymentRepository.findPaymentLinkSnapshot(paymentId)
                .orElseThrow(() -> new NoSuchElementException(PAYMENT_NOT_FOUND_MESSAGE + paymentId));
    }
}
