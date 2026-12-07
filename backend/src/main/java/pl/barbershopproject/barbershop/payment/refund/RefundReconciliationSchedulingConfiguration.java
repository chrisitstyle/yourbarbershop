
package pl.barbershopproject.barbershop.payment.refund;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Duration;

/**
 * Enables scheduled refund reconciliation when explicitly configured.
 */
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@EnableConfigurationProperties(RefundReconciliationProperties.class)
@ConditionalOnProperty(
        name = "application.refunds.reconciliation.enabled",
        havingValue = "true")
public class RefundReconciliationSchedulingConfiguration implements SchedulingConfigurer {

    private final RefundReconciliationScheduler refundScheduler;
    private final RefundReconciliationProperties reconciliationProperties;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        Duration interval = reconciliationProperties.reconciliationInterval();
        taskRegistrar.addFixedDelayTask(new FixedDelayTask(refundScheduler::reconcileOutstandingRefunds, interval, interval));
    }
}
