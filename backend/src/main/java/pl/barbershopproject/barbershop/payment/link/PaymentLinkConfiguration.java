package pl.barbershopproject.barbershop.payment.link;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentLinkProperties.class)
public class PaymentLinkConfiguration {
}
