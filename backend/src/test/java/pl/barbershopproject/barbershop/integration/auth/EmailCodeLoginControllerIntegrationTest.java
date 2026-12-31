package pl.barbershopproject.barbershop.integration.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

class EmailCodeLoginControllerIntegrationTest extends BaseIntegrationTest {

    private static final String EXISTING_EMAIL = "johndoe@example.com";
    private static final String MISSING_EMAIL = "missing@example.com";
    private static final String VALID_CODE = "123456";
    private static final String REQUEST_SUCCESS_MESSAGE =
            "Jeśli konto istnieje, kod zostanie wysłany na podany adres e-mail.";

    private static final String CODE_KEY_PREFIX = "auth:email-login-code:";
    private static final String ATTEMPTS_KEY_PREFIX = "auth:email-login-attempts:";
    private static final String REQUEST_COOLDOWN_KEY_PREFIX = "auth:email-login-request-cooldown:";

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        reset(captchaService);
        clearRedis();
    }

    @Test
    void supportsFullLengthAddressForOtpRequestAndVerification() throws Exception {
        User user = userRepository.findByEmail(EXISTING_EMAIL).orElseThrow();
        String address = email(254);
        user.setEmail(address);
        userRepository.save(user);

        mockMvc.perform(post("/login/email-code/request").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createEmailCodeRequest(address))))
                .andExpect(status().isOk());

        String codeKey = buildCodeKey(address);
        assertNotNull(stringRedisTemplate.opsForValue().get(codeKey));
        stringRedisTemplate.opsForValue().set(codeKey, Objects.requireNonNull(passwordEncoder.encode(VALID_CODE)),
                Duration.ofMinutes(10));

        ObjectNode verification = createEmailCodeVerifyRequest(address.toUpperCase(Locale.ROOT), VALID_CODE);
        mockMvc.perform(post("/login/email-code/verify").header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(verification)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getIdUser()));
        assertEquals(Boolean.FALSE, stringRedisTemplate.hasKey(codeKey));
    }

    @DisplayName("Should request email login code and store code hash when user exists")
    @Test
    void shouldRequestEmailLoginCodeAndStoreCodeHash_WhenUserExists() throws Exception {
        // given
        ObjectNode requestData = createEmailCodeRequest(EXISTING_EMAIL);

        String codeKey = buildCodeKey(EXISTING_EMAIL);
        String cooldownKey = buildCooldownKey(EXISTING_EMAIL);

        // when + then
        mockMvc.perform(post("/login/email-code/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestData)))
                .andExpect(status().isOk())
                .andExpect(content().string(REQUEST_SUCCESS_MESSAGE));

        String storedCodeHash = stringRedisTemplate.opsForValue().get(codeKey);

        assertNotNull(storedCodeHash);
        assertFalse(storedCodeHash.isBlank());
        assertNotEquals(VALID_CODE, storedCodeHash);
        assertEquals("1", stringRedisTemplate.opsForValue().get(cooldownKey));
        assertRemainingTtl(stringRedisTemplate, codeKey, Duration.ofMinutes(10));
        assertRemainingTtl(stringRedisTemplate, cooldownKey, Duration.ofMinutes(1));
    }

    @DisplayName("Should return generic message and not store code when user does not exist")
    @Test
    void shouldReturnGenericMessageAndNotStoreCode_WhenUserDoesNotExist() throws Exception {
        // given
        ObjectNode requestData = createEmailCodeRequest(MISSING_EMAIL);

        String codeKey = buildCodeKey(MISSING_EMAIL);
        String cooldownKey = buildCooldownKey(MISSING_EMAIL);

        // when + then
        mockMvc.perform(post("/login/email-code/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestData)))
                .andExpect(status().isOk())
                .andExpect(content().string(REQUEST_SUCCESS_MESSAGE));

        assertNull(stringRedisTemplate.opsForValue().get(codeKey));
        assertEquals("1", stringRedisTemplate.opsForValue().get(cooldownKey));
    }

    @DisplayName("Should verify email login code and return auth response when code is valid")
    @Test
    void shouldVerifyEmailLoginCodeAndReturnAuthResponse_WhenCodeIsValid() throws Exception {
        // given
        User user = userRepository.findByEmail(EXISTING_EMAIL)
                .orElseThrow();

        String codeKey = buildCodeKey(EXISTING_EMAIL);
        String verificationAttemptsKey = buildVerificationAttemptsKey(EXISTING_EMAIL);
        stringRedisTemplate.opsForValue().set(verificationAttemptsKey, "1", Duration.ofMinutes(10));

        stringRedisTemplate.opsForValue().set(
                codeKey,
                Objects.requireNonNull(passwordEncoder.encode(VALID_CODE)),
                Duration.ofMinutes(10)
        );

        ObjectNode verifyData = createEmailCodeVerifyRequest(EXISTING_EMAIL.toUpperCase(Locale.ROOT), VALID_CODE);

        // when + then
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyData)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.id").value(user.getIdUser()))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(cookie().exists("refresh_token"))
                .andExpect(cookie().httpOnly("refresh_token", true));

        assertNull(stringRedisTemplate.opsForValue().get(codeKey));
        assertNull(stringRedisTemplate.opsForValue().get(verificationAttemptsKey));
    }

    @Test
    void acceptsCorrectCodeOnFifthAttempt() throws Exception {
        String codeKey = buildCodeKey(EXISTING_EMAIL);
        String verificationAttemptsKey = buildVerificationAttemptsKey(EXISTING_EMAIL);
        stringRedisTemplate.opsForValue().set(codeKey, Objects.requireNonNull(passwordEncoder.encode(VALID_CODE)),
                Duration.ofMinutes(10));
        stringRedisTemplate.opsForValue().set(verificationAttemptsKey, "4", Duration.ofMinutes(10));

        ObjectNode request = createEmailCodeVerifyRequest(EXISTING_EMAIL, VALID_CODE);
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        assertNull(stringRedisTemplate.opsForValue().get(codeKey));
        assertNull(stringRedisTemplate.opsForValue().get(verificationAttemptsKey));
        verifyRejectedCode(VALID_CODE);
    }

    @Test
    void repairsMissingExpirationOnFifthAttemptAndRejectsTheSixthEvenWithTheRightCode() throws Exception {
        String codeKey = buildCodeKey(EXISTING_EMAIL);
        String verificationAttemptsKey = buildVerificationAttemptsKey(EXISTING_EMAIL);
        stringRedisTemplate.opsForValue().set(codeKey, Objects.requireNonNull(passwordEncoder.encode(VALID_CODE)),
                Duration.ofMinutes(10));
        stringRedisTemplate.opsForValue().set(verificationAttemptsKey, "4");
        assertEquals(-1L, stringRedisTemplate.getExpire(verificationAttemptsKey));

        verifyRejectedCode("000000");
        assertEquals("5", stringRedisTemplate.opsForValue().get(verificationAttemptsKey));
        assertRemainingTtl(stringRedisTemplate, verificationAttemptsKey, Duration.ofMinutes(10));

        verifyRejectedCode(VALID_CODE);
        assertNull(stringRedisTemplate.opsForValue().get(codeKey));
        assertNull(stringRedisTemplate.opsForValue().get(verificationAttemptsKey));
    }

    private void verifyRejectedCode(String code) throws Exception {
        ObjectNode request = createEmailCodeVerifyRequest(EXISTING_EMAIL, code);
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or expired login code"));
    }

    @DisplayName("Should return unauthorized when email login code is invalid")
    @Test
    void shouldReturnUnauthorized_WhenEmailLoginCodeIsInvalid() throws Exception {
        // given
        String codeKey = buildCodeKey(EXISTING_EMAIL);

        stringRedisTemplate.opsForValue().set(
                codeKey,
                Objects.requireNonNull(passwordEncoder.encode(VALID_CODE)),
                Duration.ofMinutes(10)
        );

        ObjectNode verifyData = createEmailCodeVerifyRequest(EXISTING_EMAIL, "000000");

        // when + then
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyData)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or expired login code"))
                .andExpect(jsonPath("$.status").value("UNAUTHORIZED"));

        String verificationAttemptsKey = buildVerificationAttemptsKey(EXISTING_EMAIL);
        assertEquals("1", stringRedisTemplate.opsForValue().get(verificationAttemptsKey));
        assertRemainingTtl(stringRedisTemplate, verificationAttemptsKey, Duration.ofMinutes(10));
    }

    @DisplayName("Should return unauthorized when email login code does not exist")
    @Test
    void shouldReturnUnauthorized_WhenEmailLoginCodeDoesNotExist() throws Exception {
        // given
        ObjectNode verifyData = createEmailCodeVerifyRequest(EXISTING_EMAIL, VALID_CODE);

        // when + then
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyData)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or expired login code"))
                .andExpect(jsonPath("$.status").value("UNAUTHORIZED"));
    }

    @DisplayName("Should return bad request when email login code has invalid format")
    @Test
    void shouldReturnBadRequest_WhenEmailLoginCodeHasInvalidFormat() throws Exception {
        // given
        ObjectNode verifyData = createEmailCodeVerifyRequest(EXISTING_EMAIL, "123");

        // when + then
        mockMvc.perform(post("/login/email-code/verify")
                        .header("Origin", TrustedFrontend.PRODUCTION.origin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyData)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("Code must contain 6 digits"));
    }

    private ObjectNode createEmailCodeRequest(String email) {
        return objectMapper.createObjectNode()
                .put("email", email);
    }

    private ObjectNode createEmailCodeVerifyRequest(String email, String code) {
        return objectMapper.createObjectNode()
                .put("email", email)
                .put("code", code);
    }

    private String buildCodeKey(String email) {
        return CODE_KEY_PREFIX + sha256Hex(normalizeEmail(email));
    }

    private String buildVerificationAttemptsKey(String email) {
        return ATTEMPTS_KEY_PREFIX + sha256Hex(normalizeEmail(email));
    }

    private String buildCooldownKey(String email) {
        return REQUEST_COOLDOWN_KEY_PREFIX + sha256Hex(normalizeEmail(email));
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashedBytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hashedBytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }

    private void clearRedis() {
        RedisConnectionFactory connectionFactory = Objects.requireNonNull(
                stringRedisTemplate.getConnectionFactory()
        );

        try (RedisConnection connection = connectionFactory.getConnection()) {
            connection.serverCommands().flushDb();
        }
    }
}
