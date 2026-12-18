package pl.barbershopproject.barbershop.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;
import pl.barbershopproject.barbershop.auth.refresh.RefreshCookieService;

import java.io.IOException;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/**
 * Protects operations that issue, rotate or clear a browser credential, including
 * login before a cookie exists. Only a missing Origin permits a Referer fallback.
 * A refresh without a cookie cannot change state and retains its normal 401 response.
 */
final class TrustedOriginFilter extends OncePerRequestFilter {
    private static final RequestMatcher ISSUE_OR_CLEAR = new OrRequestMatcher(
            pathPattern(HttpMethod.POST, "/login"),
            pathPattern(HttpMethod.POST, "/register"),
            pathPattern(HttpMethod.POST, "/login/email-code/verify"),
            pathPattern(HttpMethod.POST, "/auth/logout"));
    private static final RequestMatcher REFRESH = pathPattern(HttpMethod.POST, "/auth/refresh");

    private final TrustedFrontend frontend;

    TrustedOriginFilter(TrustedFrontend frontend) {
        this.frontend = frontend;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return !ISSUE_OR_CLEAR.matches(request) && !(REFRESH.matches(request)
                && WebUtils.getCookie(request, RefreshCookieService.REFRESH_COOKIE_NAME) != null);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        if (!isTrusted(request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isTrusted(HttpServletRequest request) {
        var origins = request.getHeaders(HttpHeaders.ORIGIN);
        if (origins.hasMoreElements()) {
            return frontend.origin().equals(origins.nextElement()) && !origins.hasMoreElements();
        }
        var referers = request.getHeaders(HttpHeaders.REFERER);
        return referers.hasMoreElements() && frontend.trustsReferer(referers.nextElement())
                && !referers.hasMoreElements();
    }
}
