package pl.barbershopproject.barbershop.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import pl.barbershopproject.barbershop.annotation.RateLimited;
import pl.barbershopproject.barbershop.valkey.FixedWindowCounter;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;

/** Enforces per-IP and per-endpoint request limits declared by {@link RateLimited}. */
@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private final FixedWindowCounter fixedWindowCounter;

    /**
     * Counts annotated requests per client IP and endpoint. A missing count allows
     * the request, while Valkey failures propagate to the caller.
     *
     * @return false when the request exceeds the limit and a 429 response was written
     */
    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                             @NonNull Object handler) throws IOException {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        RateLimited rateLimited = handlerMethod.getMethodAnnotation(RateLimited.class);
        if (rateLimited == null) {
            return true;
        }

        String rateLimitKey = "rate_limit:" + getClientIp(request) + ":"
                + resolveRateLimitEndpoint(request, handlerMethod);
        Duration windowDuration = Duration.ofSeconds(rateLimited.timeWindowSeconds());
        Long requestCount = fixedWindowCounter.increment(rateLimitKey, windowDuration);

        if (requestCount != null && requestCount > rateLimited.limit()) {
            blockRequest(response, rateLimitKey, rateLimited);
            return false;
        }

        return true;
    }

    /** Keeps Retry-After in seconds and rounds up only the minutes shown to the client. */
    private void blockRequest(HttpServletResponse response, String rateLimitKey, RateLimited rateLimited)
            throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());

        Long remainingTtlSeconds = fixedWindowCounter.getRemainingTtlSeconds(rateLimitKey);
        long retryAfterSeconds = resolveRetryAfterSeconds(remainingTtlSeconds, rateLimited);

        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));

        long retryAfterMinutes = Math.ceilDiv(retryAfterSeconds, 60L);
        String message = "Przekroczono limit zapytań. Spróbuj ponownie za około %d minut."
                .formatted(retryAfterMinutes);

        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write(message);
    }

    /** Falls back to the configured window only when Valkey reports no usable TTL. */
    private long resolveRetryAfterSeconds(@Nullable Long remainingTtlSeconds, RateLimited rateLimited) {
        if (remainingTtlSeconds != null && remainingTtlSeconds >= 0) {
            return remainingTtlSeconds;
        }

        return rateLimited.timeWindowSeconds();
    }

    /**
     * Identifies the endpoint whose requests share one counter.
     *
     * <p>Spring MVC stores the path pattern of the matched endpoint in
     * {@link HandlerMapping#BEST_MATCHING_PATTERN_ATTRIBUTE}. Unlike the request URI, the pattern is the same for
     * percent-encoded forms of a path and for all values of its path variables.</p>
     *
     * <p>If the attribute is missing, the identifier is built from the controller class, the method name and the
     * parameter types, which tell overloaded methods apart. The client cannot influence it, and it never equals
     * a pattern such as {@code /login}, because it does not start with a slash.</p>
     *
     * @return the matched path pattern, or an identifier such as
     * {@code com.example.AuthController#login(java.lang.String)}
     */
    private String resolveRateLimitEndpoint(HttpServletRequest request, HandlerMethod handlerMethod) {
        Object matchedPattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (matchedPattern != null) {
            return matchedPattern.toString();
        }

        String parameterTypes = Arrays.stream(handlerMethod.getMethod().getParameterTypes())
                .map(Class::getName)
                .collect(Collectors.joining(","));
        return "%s#%s(%s)".formatted(handlerMethod.getBeanType().getName(), handlerMethod.getMethod().getName(),
                parameterTypes);
    }

    /** Uses the first forwarded address when present, otherwise the direct peer address. */
    private String getClientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null) {
            return request.getRemoteAddr();
        }

        return forwardedFor.split(",")[0];
    }
}
