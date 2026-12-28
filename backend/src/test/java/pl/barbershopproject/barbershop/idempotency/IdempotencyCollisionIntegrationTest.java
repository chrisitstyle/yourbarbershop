package pl.barbershopproject.barbershop.idempotency;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.idempotency.IdempotencyOperation.ORDER_CREATION;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUserPrincipal;

class IdempotencyCollisionIntegrationTest extends BaseIntegrationTest {

    private static final String KEY = "concurrent-order-registration";
    private static final int TIMEOUT_SECONDS = 15;

    @MockitoSpyBean
    private IdempotencyRequestRepository repository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private UserRepository users;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private ObjectMapper mapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @ParameterizedTest
    @EnumSource(value = IdempotencyOperation.class, names = {"ORDER_CREATION", "GUEST_ORDER_CREATION"})
    void shouldRollBackBeforeRetryAndReturnCompetingOrder(IdempotencyOperation operation) throws Exception {
        var firstLookup = new CountDownLatch(1);
        var competingRequestCompleted = new CountDownLatch(1);
        var rolledBack = new AtomicBoolean();
        var lookups = new AtomicInteger();
        var repositoryDelegate = mockingDetails(repository).getMockCreationSettings().getDefaultAnswer();

        doAnswer(invocation -> {
            int lookup = lookups.incrementAndGet();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            if (lookup == 3) {
                assertThat(rolledBack).isTrue();
            }
            Object result = repositoryDelegate.answer(invocation);
            if (lookup == 1) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        rolledBack.set(status == STATUS_ROLLED_BACK);
                    }
                });
                // Keep the empty lookup result until the competing request has committed the same key.
                firstLookup.countDown();
                assertThat(competingRequestCompleted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            }
            return result;
        }).when(repository).findByOperationAndIdempotencyKey(operation, KEY);

        Cache cache = orderCache(operation);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> createdOrderId(operation));
            long competingId;
            try {
                assertThat(firstLookup.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
                cache.putIfAbsent(KEY, "before creation");
                assertThat(cache.get(KEY, String.class)).isEqualTo("before creation");
                competingId = createdOrderId(operation);
                awaitCacheEviction(cache);
                cache.putIfAbsent(KEY, "stale");
                assertThat(cache.get(KEY, String.class)).isEqualTo("stale");
            } finally {
                competingRequestCompleted.countDown();
            }

            assertThat(pending.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(competingId);
            awaitCacheEviction(cache);
        } finally {
            cache.evictIfPresent(KEY);
        }

        assertThat(lookups).hasValue(3);
        verify(repository, times(2)).saveAndFlush(any(IdempotencyRequest.class));
        assertCreationCounts(operation, 1);
        assertThat(jdbc.queryForObject(
                "SELECT status FROM idempotency_request WHERE idempotency_key = ?", String.class, KEY))
                .isEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @EnumSource(value = IdempotencyOperation.class, names = {"ORDER_CREATION", "GUEST_ORDER_CREATION"})
    void shouldReturnConflictAndKeepCacheWhenBothRegistrationsCollide(IdempotencyOperation operation)
            throws Exception {
        doThrow(new DataIntegrityViolationException("Duplicate idempotency key"))
                .when(repository).saveAndFlush(any(IdempotencyRequest.class));
        Cache cache = orderCache(operation);
        cache.putIfAbsent(KEY, "unchanged");
        try {
            submitOrder(operation)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Żądanie z tym Idempotency-Key jest już przetwarzane"));

            assertThat(cache.get(KEY, String.class)).isEqualTo("unchanged");
        } finally {
            cache.evictIfPresent(KEY);
        }

        verify(repository, times(2)).saveAndFlush(any(IdempotencyRequest.class));
        assertCreationCounts(operation, 0);
    }

    private void awaitCacheEviction(Cache cache) {
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> assertThat(cache.get(KEY)).isNull());
    }

    private Cache orderCache(IdempotencyOperation operation) {
        return Objects.requireNonNull(cacheManager.getCache(operation == ORDER_CREATION ? "orders" : "guestOrders"));
    }

    private long createdOrderId(IdempotencyOperation operation) throws Exception {
        var response = submitOrder(operation).andExpect(status().isCreated()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString())
                .get(operation == ORDER_CREATION ? "orderId" : "guestOrderId").asLong();
    }

    private ResultActions submitOrder(IdempotencyOperation operation) throws Exception {
        var request = post(operation == ORDER_CREATION ? "/orders" : "/guestorders")
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON);
        var body = mapper.createObjectNode()
                .put("idOffer", jdbc.queryForObject("SELECT MIN(id_offer) FROM offer", Long.class))
                .put("visitDate", "2026-01-19T12:00")
                .put("paymentMethod", "GOTOWKA");
        if (operation == ORDER_CREATION) {
            var user = users.findByEmail("johndoe@example.com").orElseThrow();
            request.header("Authorization", "Bearer " + jwtService.generateAccessToken(createUserPrincipal(user)));
        } else {
            body.put("firstname", "Guest")
                    .put("lastname", "Collision")
                    .put("phonenumber", "123456789")
                    .put("email", "guest.collision@example.com");
        }
        return mockMvc.perform(request.content(mapper.writeValueAsString(body)));
    }

    private void assertCreationCounts(IdempotencyOperation operation, int expected) {
        String orderCount = operation == ORDER_CREATION
                ? "SELECT COUNT(*) FROM user_order" : "SELECT COUNT(*) FROM guest_order";
        assertThat(jdbc.queryForObject(orderCount, Integer.class)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment", Integer.class)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointment_slot", Integer.class)).isEqualTo(expected * 6);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class)).isEqualTo(expected);
    }
}
