package pl.barbershopproject.barbershop.integration.payment;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import pl.barbershopproject.barbershop.payment.PaymentRepository;
import pl.barbershopproject.barbershop.payment.creation.PaymentCreationService;
import pl.barbershopproject.barbershop.payment.stripe.StripeConfiguration;
import pl.barbershopproject.barbershop.utils.TestClockConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PaymentCurrencyConfigurationIntegrationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestClockConfig.class, StripeConfiguration.class, PaymentCreationService.class)
            .withPropertyValues("stripe.secret-key=sk_test_currency", "stripe.webhook-secret=whsec_test_currency")
            .withPropertyValues("stripe.success-url=https://frontend.example/payment/success",
                    "stripe.cancel-url=https://frontend.example/payment/cancel")
            .withBean(PaymentRepository.class, () -> mock(PaymentRepository.class));

    @Test
    void shouldStartWithMixedCasePln() {
        contextRunner.withPropertyValues("stripe.currency=pLn")
                .run(context -> assertThat(context).hasSingleBean(PaymentCreationService.class));
    }

    @Test
    void shouldFailAtStartupWithUnsupportedStripeCurrency() {
        contextRunner.withPropertyValues("stripe.currency=EUR").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage("Invalid stripe.currency 'EUR'. Only PLN is supported.");
        });
    }
}
