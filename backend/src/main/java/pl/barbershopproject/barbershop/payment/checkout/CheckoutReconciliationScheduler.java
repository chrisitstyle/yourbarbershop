package pl.barbershopproject.barbershop.payment.checkout;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import pl.barbershopproject.barbershop.payment.PaymentRepository;

import java.time.Clock;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "application.checkout.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class CheckoutReconciliationScheduler {
    private final PaymentRepository payments;
    private final CheckoutReconciliationProperties settings;
    private final CheckoutReconciliationService service;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${application.checkout.interval:1m}", initialDelayString = "${application.checkout.interval:1m}")
    public void reconcileDuePayments() {
        for (Long id : payments.findDueCheckouts(clock.instant(), PageRequest.of(0, settings.batchSize()))) {
            try {
                service.reconcile(id);
            } catch (RuntimeException exception) {
                log.warn("Checkout claim failed for payment {} ({})", id, exception.getClass().getSimpleName());
            }
        }
    }
}
