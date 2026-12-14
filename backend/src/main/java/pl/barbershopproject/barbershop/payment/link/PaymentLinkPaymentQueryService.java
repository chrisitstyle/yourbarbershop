package pl.barbershopproject.barbershop.payment.link;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;

import java.util.Objects;

/** Reads the current payment and reservation in one query, independent of the web request's entity cache. */
@Service
@RequiredArgsConstructor
public class PaymentLinkPaymentQueryService {

    private final PaymentRepository paymentRepository;

    @Transactional(readOnly = true)
    public PaymentLinkPaymentData getPayment(Long paymentId) {
        Objects.requireNonNull(
                paymentId,
                "Payment ID nie może być null");

        return paymentRepository.findPaymentLinkSnapshot(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));
    }
}
