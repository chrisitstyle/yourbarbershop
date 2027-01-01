package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.jdbc.SqlMergeMode;
import org.testcontainers.containers.GenericContainer;
import pl.barbershopproject.barbershop.auth.captcha.CaptchaService;
import pl.barbershopproject.barbershop.utils.TestClockConfig;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestClockConfig.class)
@ActiveProfiles("integration-test")
@Sql(scripts = "/sql/integration-base-data.sql",
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD,
        config = @SqlConfig(transactionMode = SqlConfig.TransactionMode.ISOLATED))

@Sql(scripts = "/sql/clear-database.sql",
        executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD,
        config = @SqlConfig(
                transactionMode = SqlConfig.TransactionMode.ISOLATED))
@SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
public abstract class BaseIntegrationTest extends BaseTestEnvironment {

    @Autowired
    protected Clock clock;

    @MockitoBean
    private JavaMailSender javaMailSender;

    @MockitoBean
    protected CaptchaService captchaService;

    @SuppressWarnings("resource")
    static final GenericContainer<?> valkeyContainer = new GenericContainer<>("valkey/valkey:8")
                    .withExposedPorts(6379);

    static {valkeyContainer.start();}

    /**
     * Removes request counters, login code limits and cached orders and offers left by earlier tests. Test data is
     * inserted with SQL, which does not invalidate the cache. The order cache generation is kept.
     *
     * <p>All test classes in one JVM share the Valkey container, but run one after another. Each parallel test JVM
     * starts its own container, so this never affects another running test.</p>
     */
    @BeforeEach
    void clearSharedValkeyEntries(@Autowired StringRedisTemplate redis) {
        for (String keyPattern : List.of("rate_limit:*", "auth:email-login-*", "v2:orders::*", "v2:offers::*")) {
            redis.delete(redis.keys(keyPattern));
        }
    }

    /** Checks the TTL stored in Valkey, allowing for elapsed time since the write. */
    protected static void assertRemainingTtl(StringRedisTemplate redis, String key, Duration expected) {
        assertThat(redis.getExpire(key)).as("Remaining TTL in seconds")
                .isBetween(expected.minusSeconds(10).toSeconds(), expected.toSeconds());
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector",
                SqlStatementRecorder.class::getName);
        registry.add(
                "spring.data.redis.host",
                valkeyContainer::getHost
        );
        registry.add(
                "spring.data.redis.port",
                () -> valkeyContainer.getMappedPort(6379)
        );
    }
}
