package pl.barbershopproject.barbershop.valkey;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** Counts events in a fixed window starting with the first increment in Valkey. */
@Component
@RequiredArgsConstructor
public class FixedWindowCounter {

    private static final RedisScript<Long> INCREMENT_AND_SET_EXPIRATION_SCRIPT = RedisScript.of("""
            local incrementedCount = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[1], 'NX')
            return incrementedCount
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * Atomically increments the counter without extending an existing expiration.
     * A persistent counter keeps its count and receives a full window on the next increment.
     *
     * @param key existing application key format
     * @param windowDuration fixed window length with millisecond precision
     * @return the incremented count, or null if the template supplies no immediate result
     * @throws IllegalArgumentException if the window is shorter than one millisecond
     */
    public @Nullable Long increment(String key, Duration windowDuration) {
        long windowMillis = windowDuration.toMillis();
        if (windowMillis < 1) {
            throw new IllegalArgumentException("Counter window must be at least one millisecond");
        }

        return stringRedisTemplate.execute(
                INCREMENT_AND_SET_EXPIRATION_SCRIPT, List.of(key), Long.toString(windowMillis)
        );
    }

    /**
     * Reads the remaining window without changing the counter or its expiration.
     *
     * @param key counter key
     * @return remaining seconds (including zero), -1 for a persistent key, -2 for
     *         a missing key, or null if the template supplies no immediate result
     */
    public @Nullable Long getRemainingTtlSeconds(String key) {
        return stringRedisTemplate.getExpire(key);
    }
}
