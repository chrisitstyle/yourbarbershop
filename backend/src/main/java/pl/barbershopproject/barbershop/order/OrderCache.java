package pl.barbershopproject.barbershop.order;

import org.springframework.cache.Cache;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import pl.barbershopproject.barbershop.appointment.live.AppointmentCalendarChangedEvent;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.order.event.OrderEvents;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;

/**
 * Coordinates all registered order views in Valkey. A shared generation prevents a slow cache miss
 * from restoring a pre-commit snapshot after another request has invalidated the cache.
 * Changes are consumed synchronously, independently of SSE and asynchronous audit persistence.
 */
@Component
class OrderCache {
    private static final String CACHE_NAME = "orders";
    // Outside the entry prefix so clearing the cache never resets the generation.
    private static final String GENERATION_KEY = "v2:orders:generation";
    private static final RedisScript<byte[]> STORE_IF_CURRENT = RedisScript.of("""
            if (redis.call('GET', KEYS[1]) or '0') == ARGV[1] then
                return redis.call('SET', KEYS[2], ARGV[2], 'PX', ARGV[3])
            end
            return nil
            """, byte[].class);

    private final Cache entries;
    private final RedisCacheConfiguration config;
    private final StringRedisTemplate redis;

    OrderCache(RedisCacheManager caches, StringRedisTemplate redis) {
        this.entries = Objects.requireNonNull(caches.getCache(CACHE_NAME));
        this.config = Objects.requireNonNull(caches.getCacheConfigurations().get(CACHE_NAME));
        this.redis = redis;
    }

    /**
     * Loads a committed view on a miss. An enclosing transaction may see uncommitted changes
     * or an older MySQL snapshot, so its reads must stay private to that transaction.
     *
     * @param key existing list, order ID or status key
     * @param load database read and DTO mapping
     * @return the cached view or the snapshot observed by this request
     */
    @SuppressWarnings("unchecked")
    <T> T get(String key, Supplier<T> load) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return load.get();
        Cache.ValueWrapper cached = entries.get(key);
        if (cached != null) return (T) cached.get();

        String generation = Objects.requireNonNullElse(redis.opsForValue().get(GENERATION_KEY), "0");
        T snapshot = load.get();
        // Compare and publish atomically. A separate GET followed by Cache.put would reopen the race.
        var serialized = config.getValueSerializationPair().write(snapshot);
        byte[] payload = new byte[serialized.remaining()];
        serialized.get(payload);
        long ttlMillis = config.getTtlFunction().getTimeToLive(key, snapshot).toMillis();
        redis.execute(STORE_IF_CURRENT, RedisSerializer.byteArray(), RedisSerializer.byteArray(),
                List.of(GENERATION_KEY, config.getKeyPrefixFor(CACHE_NAME) + key),
                generation.getBytes(UTF_8), payload, Long.toString(ttlMillis).getBytes(UTF_8));
        return snapshot;
    }

    /** Invalidate before any SSE notification can prompt a client to reload the appointment. */
    @Order(0)
    @TransactionalEventListener(phase = AFTER_COMMIT)
    void appointmentChanged(AppointmentCalendarChangedEvent event) {
        if (event.isRegisteredOrder()) invalidate();
    }

    /** Profiles and catalogue links are part of the DTO even when the order version is unchanged. */
    @Order(0)
    @TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)
    void relatedDataChanged(AuditEvent event) {
        switch (event.action()) {
            case USER_UPDATED, USER_DELETED, OFFER_DELETED -> invalidate();
            default -> { }
        }
    }

    /** A successful public replay retains its eviction guarantee without a second creation or SSE event. */
    @TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)
    void creationReplayed(OrderEvents.CreationReplayed event) {
        invalidate();
    }

    private void invalidate() {
        redis.opsForValue().increment(GENERATION_KEY);
        entries.invalidate();
    }
}
