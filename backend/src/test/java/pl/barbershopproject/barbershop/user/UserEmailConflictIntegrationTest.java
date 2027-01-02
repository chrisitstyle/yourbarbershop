package pl.barbershopproject.barbershop.user;

import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.event.UserRegisteredEvent;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;

import java.sql.SQLIntegrityConstraintViolationException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

/** Exercises actual MySQL uniqueness checks and verifies committed state outside request transactions. */
@RecordApplicationEvents
class UserEmailConflictIntegrationTest extends BaseIntegrationTest {

    private static final String EMAIL = "shared@example.com";
    private static final String REGISTRATION_CONFLICT = "Użytkownik o podanym adresie e-mail już istnieje";
    private static final String PROFILE_CONFLICT = "Użytkownik o podanym emailu istnieje!";

    @Autowired private UserRepository users;
    @Autowired private UserService userService;
    @Autowired private TrustedFrontend frontend;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationEvents events;
    @Autowired private CacheManager caches;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtService jwtService;

    private String authorization;
    private MockMvc mvc;
    private User administrator;
    private User customer;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        try (RedisConnection connection =
                     Objects.requireNonNull(redis.getConnectionFactory()).getConnection()) {
            connection.serverCommands().flushDb();
        }

        administrator = users.findByEmail("admin@test.com").orElseThrow();
        authorization = "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(administrator));
        customer = users.findByEmail("johndoe@example.com").orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(ints = {45, 46, 199, 200, 201, 253, 254})
    void preservesAddressesAcrossRegistrationAndProfileChanges(int length) throws Exception {
        String address = email(length);
        mvc.perform(create(true, address)).andExpect(status().isOk());
        assertThat(users.findByEmail(address).orElseThrow().getEmail()).isEqualTo(address);
        assertThat(events.stream(UserRegisteredEvent.class)).extracting(UserRegisteredEvent::email)
                .containsExactly(address);

        String adminCreatedAddress = "z" + address.substring(1);
        mvc.perform(create(false, adminCreatedAddress)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(adminCreatedAddress));

        String updatedAddress = "y" + address.substring(1);
        mvc.perform(update(customer, updatedAddress)).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(updatedAddress));
        assertThat(users.findById(customer.getIdUser()).orElseThrow().getEmail()).isEqualTo(updatedAddress);
    }

    @Test
    void rejectsInvalidAddressesBeforeWriting() throws Exception {
        long initialCount = users.count();
        mvc.perform(create(false, "legacy-invalid")).andExpect(status().isBadRequest());
        mvc.perform(create(false, email(255))).andExpect(status().isBadRequest());
        mvc.perform(create(true, email(255))).andExpect(status().isBadRequest());
        mvc.perform(update(customer, email(255))).andExpect(status().isBadRequest());

        assertThat(users.count()).isEqualTo(initialCount);
        assertUnchanged(customer);
        assertThat(events.stream(UserRegisteredEvent.class)).isEmpty();
        assertThat(events.stream(AuditEvent.class)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login", "/forgot-password", "/login/email-code/request", "/login/email-code/verify"})
    void rejectsOversizedAuthenticationAddress(String endpoint) throws Exception {
        String extraFields = switch (endpoint) {
            case "/login" -> ",\"password\":\"Test1234!\"";
            case "/forgot-password" -> ",\"captchaToken\":\"test\"";
            case "/login/email-code/verify" -> ",\"code\":\"123456\"";
            default -> "";
        };

        mvc.perform(post(endpoint).header("Origin", frontend.origin()).contentType(APPLICATION_JSON)
                        .content("""
                                {"email":"%s"%s}
                                """.formatted(email(255), extraFields)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.email").value("Przekroczono limit 254 znaków dla adresu e-mail"));
        assertThat(events.stream(PasswordResetRequestedEvent.class)).isEmpty();
    }

    @Test
    void acceptsFullLengthLoginAndResetAndRejectsDuplicateByCollation() throws Exception {
        String address = email(254);
        mvc.perform(create(false, address)).andExpect(status().isCreated());
        assertConflict(mvc.perform(create(true, "A" + address.substring(1))).andReturn(), REGISTRATION_CONFLICT);

        mvc.perform(post("/login").header("Origin", frontend.origin()).contentType(APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Secret password 123"}
                                """.formatted(address)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty());

        mvc.perform(post("/forgot-password").contentType(APPLICATION_JSON)
                        .content("""
                                {"email":"%s","captchaToken":"test"}
                                """.formatted(address)))
                .andExpect(status().isOk());
        assertThat(events.stream(PasswordResetRequestedEvent.class)).extracting(PasswordResetRequestedEvent::email)
                .containsExactly(address);
    }

    private static List<Arguments> competingRegistrations() {
        return List.of(
                Arguments.of(true, true, EMAIL),
                Arguments.of(false, false, EMAIL),
                Arguments.of(true, false, EMAIL),
                Arguments.of(true, false, email(254))
        );
    }

    @ParameterizedTest
    @MethodSource("competingRegistrations")
    void onlyOneCreationSucceedsAfterBothAvailabilityChecksPass(
            boolean firstPublic, boolean secondPublic, String address
    ) throws Exception {
        List<MvcResult> responses = race(create(firstPublic, address), create(secondPublic, address));
        boolean firstWon = responses.getFirst().getResponse().getStatus() != 422;
        boolean publicWinner = firstWon ? firstPublic : secondPublic;
        boolean publicLoser = firstWon ? secondPublic : firstPublic;

        status().is(publicWinner ? 200 : 201).match(responses.get(firstWon ? 0 : 1));
        assertConflict(responses.get(firstWon ? 1 : 0), publicLoser ? REGISTRATION_CONFLICT : PROFILE_CONFLICT);

        assertSingleOwner(address);
        assertThat(events.stream(UserRegisteredEvent.class).count()).isEqualTo(publicWinner ? 1 : 0);
        assertAudit(ActionType.USER_CREATED, publicWinner ? 0 : 1);
    }

    @Test
    void concurrentUpdatesCommitOnlyTheWinningProfile() throws Exception {
        List<MvcResult> responses = race(update(customer, EMAIL), update(administrator, EMAIL));
        boolean customerWon = responses.getFirst().getResponse().getStatus() == 200;

        status().isOk().match(responses.get(customerWon ? 0 : 1));
        assertConflict(responses.get(customerWon ? 1 : 0), PROFILE_CONFLICT);

        assertSingleOwner(EMAIL);
        assertUnchanged(customerWon ? administrator : customer);
        assertAudit(ActionType.USER_UPDATED, 1);
    }

    @Test
    void caseInsensitiveConflictsPreserveProfileAndWarmOrderCache() throws Exception {
        Cache orders = Objects.requireNonNull(caches.getCache("orders"));
        mvc.perform(get("/orders").header("Authorization", authorization)).andExpect(status().isOk());
        assertThat(orders.get("all")).isNotNull();

        String occupiedEmail = "ADMIN@test.com";
        assertConflict(mvc.perform(create(true, occupiedEmail)).andReturn(), REGISTRATION_CONFLICT);
        assertConflict(mvc.perform(create(false, occupiedEmail)).andReturn(), PROFILE_CONFLICT);
        assertConflict(mvc.perform(update(customer, occupiedEmail)).andReturn(), PROFILE_CONFLICT);

        assertUnchanged(customer);
        assertThat(orders.get("all")).isNotNull();
        assertThat(events.stream(UserRegisteredEvent.class).count()).isZero();
        assertAudit(ActionType.USER_CREATED, 0);
        assertAudit(ActionType.USER_UPDATED, 0);
    }

    @Test
    void unrelatedNotNullFailureDoesNotBecomeAnEmailConflict() {
        // Bypass MVC validation to exercise the MySQL constraint through the same insert.
        UserCreationDTO invalidProfile = new UserCreationDTO(null, "Profile", EMAIL, "Test1234!", "USER");

        assertThatThrownBy(() -> userService.addUser(invalidProfile))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasRootCauseInstanceOf(SQLIntegrityConstraintViolationException.class);

        assertThat(users.existsByEmail(EMAIL)).isFalse();
        assertAudit(ActionType.USER_CREATED, 0);
    }

    @Test
    void retainingOwnEmailAllowsOtherProfileChanges() throws Exception {
        mvc.perform(update(customer, customer.getEmail())).andExpect(status().isOk());

        User saved = users.findById(customer.getIdUser()).orElseThrow();
        assertThat(saved.getFirstname()).isEqualTo("Changed");
        assertThat(saved.getEmail()).isEqualTo(customer.getEmail());
        assertAudit(ActionType.USER_UPDATED, 1);
    }

    /** Pause both requests immediately before persistence, after all preliminary reads. */
    private List<MvcResult> race(MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second)
            throws Exception {
        CyclicBarrier writes = new CyclicBarrier(2);
        MethodInterceptor synchronizeWrites = invocation -> {
            String method = invocation.getMethod().getName();
            if (method.equals("save") || method.equals("saveAndFlush")) {
                writes.await(10, TimeUnit.SECONDS);
            }
            return invocation.proceed();
        };

        Advised repository = (Advised) users;
        repository.addAdvice(0, synchronizeWrites);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> left = workers.submit(() -> mvc.perform(first).andReturn());
            Future<MvcResult> right = workers.submit(() -> mvc.perform(second).andReturn());
            return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        } finally {
            repository.removeAdvice(synchronizeWrites);
        }
    }

    private MockHttpServletRequestBuilder create(boolean publicRegistration, String email) {
        MockHttpServletRequestBuilder request = publicRegistration
                ? post("/register").header("Origin", frontend.origin())
                : post("/users").header("Authorization", authorization);
        String extraField = publicRegistration ? "\"captchaToken\":\"test\"" : "\"role\":\"USER\"";
        return request.contentType(APPLICATION_JSON).content("""
                {"firstname":"Test","lastname":"Customer","email":"%s",
                 "password":"Secret password 123",%s}
                """.formatted(email, extraField));
    }

    private MockHttpServletRequestBuilder update(User account, String email) {
        return put("/users/{id}", account.getIdUser()).header("Authorization", authorization)
                .contentType(APPLICATION_JSON).content("""
                {"firstname":"Changed","lastname":"Profile","email":"%s"}
                """.formatted(email));
    }

    private void assertConflict(MvcResult response, String message) throws Exception {
        status().is(422).match(response);
        jsonPath("$.message").value(message).match(response);
        jsonPath("$.status").value("UNPROCESSABLE_CONTENT").match(response);
        jsonPath("$.timestamp").exists().match(response);
        jsonPath("$.code").doesNotExist().match(response);
    }

    private void assertSingleOwner(String address) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE email = ?", Integer.class, address))
                .isEqualTo(1);
    }

    private void assertUnchanged(User original) {
        User saved = users.findById(original.getIdUser()).orElseThrow();
        assertThat(saved.getEmail()).isEqualTo(original.getEmail());
        assertThat(saved.getFirstname()).isEqualTo(original.getFirstname());
        assertThat(saved.getLastname()).isEqualTo(original.getLastname());
    }

    private void assertAudit(ActionType action, int expectedCount) {
        assertThat(events.stream(AuditEvent.class).filter(event -> event.action() == action).count())
                .isEqualTo(expectedCount);
        await().untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = ?", Integer.class, action.name()))
                .isEqualTo(expectedCount));
    }
}
