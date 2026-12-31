package pl.barbershopproject.barbershop.offer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.SimpleKey;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;

import java.time.Duration;
import java.util.UUID;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Exercises Valkey through the application template and proxied services using the shared containers.
 * Direct repository writes bypass cache eviction so a cache hit can be distinguished from a database read.
 */
class ValkeyCacheIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RedisCacheManager cacheManager;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private OfferService offerService;

    /** SQL fixtures reuse identifiers, while the shared Valkey container outlives each test. */
    @BeforeEach
    @AfterEach
    void clearOfferCache() {
        requireNonNull(cacheManager.getCache("offers")).invalidate();
    }

    /** Verifies expiring string operations independently of the Spring Cache abstraction. */
    @Test
    void shouldStoreAndDeleteExpiringValues(@Autowired RedisConnectionFactory connectionFactory) {
        assertThat(redis.getConnectionFactory()).isSameAs(connectionFactory);
        String key = "test:valkey:" + UUID.randomUUID();
        redis.opsForValue().set(key, "available", Duration.ofMinutes(1));

        assertThat(redis.opsForValue().get(key)).isEqualTo("available");
        assertRemainingTtl(redis, key, Duration.ofMinutes(1));
        assertThat(redis.delete(key)).isTrue();
        assertThat(redis.opsForValue().get(key)).isNull();
    }

    /** Verifies that updating an offer through the service invalidates both cached representations. */
    @Test
    void shouldCacheOffersForOneDayAndEvictThemOnUpdate() {
        Cache offers = requireNonNull(cacheManager.getCache("offers"));
        Offer offer = offerRepository.findAll().getFirst();
        Long id = offer.getIdOffer();
        String originalKind = offer.getKind();
        assertThat(offerService.getSingleOffer(id).getKind()).isEqualTo(originalKind);
        assertThat(offerService.getAllOffers()).hasSize(1);
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertRemainingTtl(redis, "v2:offers::" + id, Duration.ofHours(24));
            assertThat(offers.get(SimpleKey.EMPTY)).isNotNull();
        });

        offer.setKind("Database only");
        offerRepository.saveAndFlush(offer);
        assertThat(offerService.getSingleOffer(id).getKind()).isEqualTo(originalKind);
        assertThat(offerService.getAllOffers().getFirst().getKind()).isEqualTo(originalKind);

        OfferUpdateRequestDTO update = new OfferUpdateRequestDTO("Updated haircut", offer.getCost());
        offerService.updateOffer(update, id);
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(offers.get(id)).isNull();
            assertThat(offers.get(SimpleKey.EMPTY)).isNull();
        });
        assertThat(offerService.getSingleOffer(id).getKind()).isEqualTo(update.kind());
        assertThat(offerService.getAllOffers().getFirst().getKind()).isEqualTo(update.kind());
    }
}
