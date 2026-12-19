package pl.barbershopproject.barbershop;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewFilter;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

class BarbershopApplicationTests extends BaseIntegrationTest {

    @MockitoBean
    private JwtService jwtService;

    @Autowired
    private ConfigurableApplicationContext applicationContext;

    @Test
    void contextLoads() {
        assertThat(applicationContext).isNotNull();
    }

    /** A web request must not keep an EntityManager bound through response serialization. */
    @Test
    void shouldRunWithoutOpenEntityManagerInView() {
        assertThat(applicationContext.getEnvironment().getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
        assertThat(applicationContext.getBeanNamesForType(OpenEntityManagerInViewInterceptor.class)).isEmpty();
        assertThat(applicationContext.getBeanNamesForType(OpenEntityManagerInViewFilter.class)).isEmpty();
    }

    /**
     * Verifies that the repository switch prevents Redis scanning even with Valkey available.
     * An empty set of Redis repositories alone would also pass after an unnecessary scan.
     */
    @Test
    void shouldDisableRedisRepositoryScanningAndKeepJpaRepositories() {
        var report = ConditionEvaluationReport.get(applicationContext.getBeanFactory());
        var outcomes = report.getConditionAndOutcomesBySource()
                .get(DataRedisRepositoriesAutoConfiguration.class.getName());

        assertThat(outcomes).anySatisfy(condition -> {
            assertThat(condition.getOutcome().isMatch()).isFalse();
            assertThat(condition.getOutcome().getMessage()).contains("spring.data.redis.repositories.enabled");
        });
        assertThat(applicationContext.getBeanNamesForType(DataRedisRepositoriesAutoConfiguration.class)).isEmpty();
        assertThat(applicationContext.getBeanNamesForType(JpaRepository.class)).containsExactlyInAnyOrder(
                "appointmentSlotRepository", "auditLogRepository", "guestOrderRepository",
                "idempotencyRequestRepository", "offerRepository", "orderRepository",
                "passwordResetTokenRepository", "paymentRefundRepository", "paymentRepository",
                "refreshTokenRepository", "userRepository");
    }
}
