package pl.barbershopproject.barbershop.interceptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import pl.barbershopproject.barbershop.annotation.RateLimited;
import pl.barbershopproject.barbershop.valkey.FixedWindowCounter;

import java.lang.reflect.Method;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateLimitInterceptorTest {

    @Mock
    private FixedWindowCounter fixedWindowCounter;

    private RateLimitInterceptor rateLimitInterceptor;

    @BeforeEach
    void setUp() {
        rateLimitInterceptor = new RateLimitInterceptor(fixedWindowCounter);
    }

    @Test
    void preHandle_AllowsRequest_WhenHandlerIsNotHandlerMethod() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        MockHttpServletResponse response = new MockHttpServletResponse();

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, new Object());

        // then
        assertTrue(result);
        assertEquals(200, response.getStatus());

        verifyNoInteractions(fixedWindowCounter);
    }

    @Test
    void preHandle_AllowsRequest_WhenMethodIsNotRateLimited() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/not-limited");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("notLimitedEndpoint");

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertTrue(result);
        assertEquals(200, response.getStatus());

        verifyNoInteractions(fixedWindowCounter);
    }

    @Test
    void preHandle_AllowsRequest_WhenFirstRequestIsWithinLimit() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        String rateLimitKey = "rate_limit:127.0.0.1:/login";

        when(fixedWindowCounter.increment(rateLimitKey, Duration.ofSeconds(60))).thenReturn(1L);

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertTrue(result);
        assertEquals(200, response.getStatus());

        verify(fixedWindowCounter).increment(rateLimitKey, Duration.ofSeconds(60));
        verify(fixedWindowCounter, never()).getRemainingTtlSeconds(anyString());
    }

    @Test
    void preHandle_AllowsRequest_WhenRequestIsNotFirstAndStillWithinLimit() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        String rateLimitKey = "rate_limit:127.0.0.1:/login";

        when(fixedWindowCounter.increment(rateLimitKey, Duration.ofSeconds(60))).thenReturn(2L);

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertTrue(result);
        assertEquals(200, response.getStatus());

        verify(fixedWindowCounter).increment(rateLimitKey, Duration.ofSeconds(60));
        verify(fixedWindowCounter, never()).getRemainingTtlSeconds(anyString());
    }

    @ParameterizedTest
    @CsvSource({"0,0", "1,1", "42,1", "59,1", "60,1", "61,2", "120,2", "300,5"})
    void roundsOnlyTheMessageMinutesWhenTheLimitIsExceeded(long remainingTtlSeconds, long retryAfterMinutes)
            throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        String rateLimitKey = "rate_limit:127.0.0.1:/login";

        when(fixedWindowCounter.increment(rateLimitKey, Duration.ofSeconds(60))).thenReturn(3L);
        when(fixedWindowCounter.getRemainingTtlSeconds(rateLimitKey)).thenReturn(remainingTtlSeconds);

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertFalse(result);
        assertEquals(429, response.getStatus());
        assertEquals(Long.toString(remainingTtlSeconds), response.getHeader("Retry-After"));
        assertEquals("text/plain;charset=UTF-8", response.getContentType());
        assertEquals("Przekroczono limit zapytań. Spróbuj ponownie za około %d minut.".formatted(retryAfterMinutes),
                response.getContentAsString());

        verify(fixedWindowCounter).increment(rateLimitKey, Duration.ofSeconds(60));
        verify(fixedWindowCounter).getRemainingTtlSeconds(rateLimitKey);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {-1, -2})
    void usesConfiguredWindowWhenTtlIsUnavailable(Long remainingTtlSeconds) throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        String rateLimitKey = "rate_limit:127.0.0.1:/login";

        when(fixedWindowCounter.increment(rateLimitKey, Duration.ofSeconds(60))).thenReturn(3L);
        when(fixedWindowCounter.getRemainingTtlSeconds(rateLimitKey)).thenReturn(remainingTtlSeconds);

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertFalse(result);
        assertEquals(429, response.getStatus());
        assertEquals("60", response.getHeader("Retry-After"));
        assertTrue(response.getContentAsString().contains("Przekroczono limit zapytań."));

        verify(fixedWindowCounter).increment(rateLimitKey, Duration.ofSeconds(60));
        verify(fixedWindowCounter).getRemainingTtlSeconds(rateLimitKey);
    }

    @ParameterizedTest
    @ValueSource(strings = {"198.51.100.7", "2001:db8:0:0:0:0:0:7"})
    void preHandle_UsesRemoteAddress_WhenForwardedHeadersExist(String remoteAddress) throws Exception {
        // given
        MockHttpServletRequest request = createRequest("/login");
        request.setRemoteAddr(remoteAddress);
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
        request.addHeader("Forwarded", "for=203.0.113.10");

        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        String rateLimitKey = "rate_limit:" + remoteAddress + ":/login";

        when(fixedWindowCounter.increment(rateLimitKey, Duration.ofSeconds(60))).thenReturn(1L);

        // when
        boolean result = rateLimitInterceptor.preHandle(request, response, handlerMethod);

        // then
        assertTrue(result);
        assertEquals(200, response.getStatus());

        verify(fixedWindowCounter).increment(rateLimitKey, Duration.ofSeconds(60));
    }

    @Test
    void allowsRequestWhenCounterReturnsNull() throws Exception {
        HandlerMethod handler = createHandlerMethod("limitedEndpoint");
        when(fixedWindowCounter.increment("rate_limit:127.0.0.1:/login", Duration.ofSeconds(60))).thenReturn(null);

        assertTrue(rateLimitInterceptor.preHandle(createRequest("/login"), new MockHttpServletResponse(), handler));
        verify(fixedWindowCounter, never()).getRemainingTtlSeconds(anyString());
    }

    @Test
    void propagatesConnectionFailuresWithoutRetry() throws Exception {
        HandlerMethod handler = createHandlerMethod("limitedEndpoint");
        RedisConnectionFailureException failure = new RedisConnectionFailureException("Unavailable");
        when(fixedWindowCounter.increment(anyString(), any(Duration.class))).thenThrow(failure);

        assertSame(failure, assertThrows(RedisConnectionFailureException.class,
                () -> rateLimitInterceptor.preHandle(createRequest("/login"), new MockHttpServletResponse(), handler)));
        verify(fixedWindowCounter).increment(anyString(), any(Duration.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/appointments/1", "/appointments/2", "/%61ppointments/1"})
    void countsEveryPathOfOneEndpointTogether(String requestUri) throws Exception {
        MockHttpServletRequest request = createRequest(requestUri);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/appointments/{id}");

        rateLimitInterceptor.preHandle(request, new MockHttpServletResponse(), createHandlerMethod("limitedEndpoint"));

        verify(fixedWindowCounter).increment("rate_limit:127.0.0.1:/appointments/{id}", Duration.ofSeconds(60));
    }

    @Test
    void countsByControllerMethodWhenThePatternIsMissing() throws Exception {
        HandlerMethod handlerMethod = createHandlerMethod("limitedEndpoint");

        rateLimitInterceptor.preHandle(createRequestWithoutPattern("/login"), new MockHttpServletResponse(),
                handlerMethod);
        rateLimitInterceptor.preHandle(createRequestWithoutPattern("/%6Cogin"), new MockHttpServletResponse(),
                handlerMethod);

        String rateLimitKey = "rate_limit:127.0.0.1:" + RateLimitInterceptorTest.class.getName()
                + "#limitedEndpoint()";
        verify(fixedWindowCounter, times(2)).increment(rateLimitKey, Duration.ofSeconds(60));
    }

    @Test
    void countsOverloadedMethodsSeparatelyWhenThePatternIsMissing() throws Exception {
        rateLimitInterceptor.preHandle(createRequestWithoutPattern("/login"), new MockHttpServletResponse(),
                createHandlerMethod("limitedEndpoint"));
        rateLimitInterceptor.preHandle(createRequestWithoutPattern("/login"), new MockHttpServletResponse(),
                createHandlerMethod("limitedEndpoint", String.class, int.class));

        String methodIdentifier = "rate_limit:127.0.0.1:" + RateLimitInterceptorTest.class.getName()
                + "#limitedEndpoint";
        verify(fixedWindowCounter).increment(methodIdentifier + "()", Duration.ofSeconds(60));
        verify(fixedWindowCounter).increment(methodIdentifier + "(java.lang.String,int)", Duration.ofSeconds(60));
    }

    /** Creates a request as Spring MVC passes it on for an endpoint without path variables. */
    private static MockHttpServletRequest createRequest(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRemoteAddr("127.0.0.1");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, uri);

        return request;
    }

    private static MockHttpServletRequest createRequestWithoutPattern(String uri) {
        MockHttpServletRequest request = createRequest(uri);
        request.removeAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);

        return request;
    }

    private HandlerMethod createHandlerMethod(String methodName, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Method method = RateLimitInterceptorTest.class.getDeclaredMethod(methodName, parameterTypes);
        return new HandlerMethod(this, method);
    }

    @RateLimited(limit = 2)
    void limitedEndpoint() {
        // Handler metadata for interceptor tests.
    }

    @RateLimited(limit = 2)
    void limitedEndpoint(String name, int number) {
        // Overloaded handler metadata for interceptor tests.
    }

    void notLimitedEndpoint() {
        // Handler metadata for interceptor tests.
    }
}
