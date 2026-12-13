package pl.barbershopproject.barbershop.payment.stripe;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import pl.barbershopproject.barbershop.payment.checkout.CheckoutReconciliationProperties;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({StripeProperties.class, CheckoutReconciliationProperties.class})
public class StripeConfiguration {
}
