package pl.barbershopproject.barbershop.auth.refresh;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RefreshCookieService {

    public static final String REFRESH_COOKIE_NAME = "refresh_token";

    private final RefreshTokenProperties refreshTokenProperties;

    public void addRefreshCookie(HttpServletResponse response, String refreshToken) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(refreshTokenProperties.secureCookie())
                .sameSite(refreshTokenProperties.cookieSameSite())
                .path("/auth")
                .maxAge(refreshTokenProperties.tokenLifetime())
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(refreshTokenProperties.secureCookie())
                .sameSite(refreshTokenProperties.cookieSameSite())
                .path("/auth")
                .maxAge(0)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
