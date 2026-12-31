package pl.barbershopproject.barbershop.valkey;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Checks fixed windows against Valkey's absolute expiration timestamps and stored string values. */
class FixedWindowCounterIntegrationTest extends BaseIntegrationTest {

    private static final String KEY = "test:fixed-window:first";
    private static final String OTHER_KEY = "test:fixed-window:second";
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final RedisScript<Long> EXPIRATION_TIME =
            RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private FixedWindowCounter counter;

    @AfterEach
    void deleteCounters() {
        stringRedisTemplate.delete(List.of(KEY, OTHER_KEY));
    }

    @Test
    void reportsMissingPersistentAndExpiringCountersWithoutChangingExpiration() {
        assertThat(counter.getRemainingTtlSeconds(KEY)).isEqualTo(-2L);

        stringRedisTemplate.opsForValue().set(KEY, "3");
        assertThat(counter.getRemainingTtlSeconds(KEY)).isEqualTo(-1L);

        assertThat(counter.increment(KEY, WINDOW)).isEqualTo(4L);
        Long expiration = expirationTime(KEY);
        assertThat(counter.getRemainingTtlSeconds(KEY)).isBetween(WINDOW.toSeconds() - 10, WINDOW.toSeconds());
        assertThat(expirationTime(KEY)).isEqualTo(expiration);
    }

    @Test
    void incrementsDoNotExtendOrShortenExistingWindows() {
        assertThat(counter.increment(KEY, WINDOW)).isEqualTo(1L);
        assertRemainingTtl(stringRedisTemplate, KEY, WINDOW);
        Long firstExpiration = expirationTime(KEY);

        assertThat(counter.increment(OTHER_KEY, Duration.ofMinutes(1))).isEqualTo(1L);
        Long secondExpiration = expirationTime(OTHER_KEY);
        assertThat(secondExpiration).isPositive().isLessThan(firstExpiration);

        assertThat(counter.increment(KEY, Duration.ofMinutes(1))).isEqualTo(2L);
        assertThat(counter.increment(OTHER_KEY, WINDOW)).isEqualTo(2L);
        assertThat(counter.increment(KEY, WINDOW)).isEqualTo(3L);

        assertThat(expirationTime(KEY)).isEqualTo(firstExpiration);
        assertThat(expirationTime(OTHER_KEY)).isEqualTo(secondExpiration);
        assertThat(stringRedisTemplate.opsForValue().get(KEY)).isEqualTo("3");
        assertThat(stringRedisTemplate.opsForValue().get(OTHER_KEY)).isEqualTo("2");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7})
    void simultaneousIncrementsShareOneExpiration(int initialCount) throws Exception {
        if (initialCount > 0) {
            stringRedisTemplate.opsForValue().set(KEY, Integer.toString(initialCount));
            assertThat(expirationTime(KEY)).isEqualTo(-1L);
        }

        int participants = 50;
        CyclicBarrier start = new CyclicBarrier(participants);
        Set<Long> expirations = ConcurrentHashMap.newKeySet();
        List<Future<Long>> results = new ArrayList<>();
        List<Long> observedCounts = new ArrayList<>();

        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int index = 0; index < participants; index++) {
                results.add(workers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    Long incrementedCount = counter.increment(KEY, WINDOW);
                    expirations.add(expirationTime(KEY));
                    return incrementedCount;
                }));
            }

            for (Future<Long> result : results) {
                observedCounts.add(result.get(15, TimeUnit.SECONDS));
            }
        }

        long finalCount = initialCount + participants;
        assertThat(observedCounts).containsExactlyInAnyOrderElementsOf(
                LongStream.rangeClosed(initialCount + 1L, finalCount).boxed().toList());
        assertThat(stringRedisTemplate.opsForValue().get(KEY)).isEqualTo(Long.toString(finalCount));
        assertRemainingTtl(stringRedisTemplate, KEY, WINDOW);
        assertThat(expirations).containsExactly(expirationTime(KEY));
    }

    @Test
    void startsNewWindowAfterExpiration() {
        assertThat(counter.increment(KEY, Duration.ofMillis(100))).isEqualTo(1L);
        await().atMost(Duration.ofSeconds(5)).until(() -> !stringRedisTemplate.hasKey(KEY));

        assertThat(counter.increment(KEY, WINDOW)).isEqualTo(1L);
        assertRemainingTtl(stringRedisTemplate, KEY, WINDOW);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1_000_000, 999_999})
    void invalidWindowCannotCreateOrModifyACounter(long nanos) {
        Duration invalidWindow = Duration.ofNanos(nanos);
        stringRedisTemplate.opsForValue().set(KEY, "7", WINDOW);
        Long expiration = expirationTime(KEY);

        assertThatThrownBy(() -> counter.increment(KEY, invalidWindow))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counter.increment(OTHER_KEY, invalidWindow))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(stringRedisTemplate.opsForValue().get(KEY)).isEqualTo("7");
        assertThat(expirationTime(KEY)).isEqualTo(expiration);
        assertThat(stringRedisTemplate.hasKey(OTHER_KEY)).isFalse();
    }

    @Test
    void nonNumericValueIsPreservedAndTheFailurePropagates() {
        stringRedisTemplate.opsForValue().set(KEY, "invalid");

        assertThatThrownBy(() -> counter.increment(KEY, WINDOW)).isInstanceOf(DataAccessException.class);

        assertThat(stringRedisTemplate.opsForValue().get(KEY)).isEqualTo("invalid");
        assertThat(expirationTime(KEY)).isEqualTo(-1L);
    }

    private Long expirationTime(String key) {
        return stringRedisTemplate.execute(EXPIRATION_TIME, List.of(key));
    }
}
