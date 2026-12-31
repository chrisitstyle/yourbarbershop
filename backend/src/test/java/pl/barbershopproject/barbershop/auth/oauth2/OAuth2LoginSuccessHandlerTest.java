package pl.barbershopproject.barbershop.auth.oauth2;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import pl.barbershopproject.barbershop.auth.refresh.RefreshCookieService;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenService;
import pl.barbershopproject.barbershop.config.TrustedFrontend;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

class OAuth2LoginSuccessHandlerTest {

    private static final String FRONTEND_URL = "http://localhost:3000";
    private static final String REFRESH_TOKEN = "refresh-token";

    /** Stub only the provider exchange so that Spring handles local authentication failures. */
    @ParameterizedTest
    @ValueSource(strings = {"google", "github"})
    void rejectsOversizedProviderAddressBeforeAccountOrRefreshTokenCreation(String provider) throws Exception {
        UserRepository users = mock(UserRepository.class);
        RefreshTokenService tokens = mock(RefreshTokenService.class);
        RefreshCookieService cookies = mock(RefreshCookieService.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        OAuth2LoginSuccessHandler handler = new OAuth2LoginSuccessHandler(tokens, cookies,
                List.of(new GoogleOAuth2Strategy(users, encoder), new GithubOAuth2Strategy(users, encoder)),
                TrustedFrontend.LOCAL);

        OAuth2LoginAuthenticationFilter filter = spy(new OAuth2LoginAuthenticationFilter(
                mock(ClientRegistrationRepository.class), mock(OAuth2AuthorizedClientService.class)));
        filter.setRequiresAuthenticationRequestMatcher(request -> true);
        filter.setAuthenticationSuccessHandler(handler);
        String failureUrl = FRONTEND_URL + "/login?error=social_login_failed";
        filter.setAuthenticationFailureHandler(new SimpleUrlAuthenticationFailureHandler(failureUrl));

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        OAuth2User identity = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("sub", "provider-id", "email", email(255)), "sub");
        doReturn(createAuthentication(provider, identity)).when(filter).attemptAuthentication(request, response);

        try {
            filter.doFilter(request, response, new MockFilterChain());

            assertEquals(failureUrl, response.getRedirectedUrl());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verifyNoInteractions(users, tokens, cookies, encoder);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy-invalid", "valid"})
    void keepsExistingProviderAccountsAccessible(String sample) {
        String address = sample.equals("valid") ? email(254) : sample;
        UserRepository users = mock(UserRepository.class);
        User existing = User.builder().email(address).build();
        when(users.findByEmail(address)).thenReturn(Optional.of(existing));
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        OAuth2User identity = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("sub", "provider-id", "email", address), "sub");

        assertEquals(existing, new GoogleOAuth2Strategy(users, encoder).processUser(identity));
        assertEquals(existing, new GithubOAuth2Strategy(users, encoder).processUser(identity));
        verify(users, never()).save(any(User.class));
        verifyNoInteractions(encoder);
    }

    @DisplayName("Should process OAuth2 user, create refresh token cookie and redirect to frontend")
    @Test
    void onAuthenticationSuccess_ShouldCreateRefreshCookieAndRedirect_WhenProviderIsSupported() throws Exception {
        // given
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        RefreshCookieService refreshCookieService = mock(RefreshCookieService.class);
        OAuth2UserStrategy googleStrategy = mock(OAuth2UserStrategy.class);

        when(googleStrategy.getProviderName()).thenReturn("google");

        OAuth2LoginSuccessHandler successHandler =
                new OAuth2LoginSuccessHandler(
                        refreshTokenService,
                        refreshCookieService,
                        List.of(googleStrategy),
                        TrustedFrontend.LOCAL
                );

        OAuth2User oAuth2User = createOAuth2User();
        OAuth2AuthenticationToken authentication = createAuthentication("google", oAuth2User);

        User user = User.builder()
                .idUser(1L)
                .firstname("John")
                .lastname("Doe")
                .email("john.google@example.com")
                .password("password")
                .role(Role.USER)
                .build();

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(googleStrategy.processUser(oAuth2User)).thenReturn(user);
        when(refreshTokenService.createRefreshToken(user, request)).thenReturn(REFRESH_TOKEN);

        // when
        successHandler.onAuthenticationSuccess(request, response, authentication);

        // then
        assertEquals(302, response.getStatus());
        assertEquals(
                FRONTEND_URL + "/oauth2/redirect",
                response.getRedirectedUrl()
        );

        verify(googleStrategy).processUser(oAuth2User);
        verify(refreshTokenService).createRefreshToken(user, request);
        verify(refreshCookieService).addRefreshCookie(response, REFRESH_TOKEN);
    }

    @DisplayName("Should redirect with error when provider is not supported")
    @Test
    void onAuthenticationSuccess_ShouldRedirectWithError_WhenProviderIsNotSupported() throws Exception {
        // given
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        RefreshCookieService refreshCookieService = mock(RefreshCookieService.class);
        OAuth2UserStrategy googleStrategy = mock(OAuth2UserStrategy.class);

        when(googleStrategy.getProviderName()).thenReturn("google");

        OAuth2LoginSuccessHandler successHandler =
                new OAuth2LoginSuccessHandler(
                        refreshTokenService,
                        refreshCookieService,
                        List.of(googleStrategy),
                        TrustedFrontend.LOCAL
                );

        OAuth2User oAuth2User = createOAuth2User();
        OAuth2AuthenticationToken authentication = createAuthentication("facebook", oAuth2User);

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        // when
        successHandler.onAuthenticationSuccess(request, response, authentication);

        // then
        assertEquals(302, response.getStatus());
        assertEquals(
                FRONTEND_URL + "/login?error=unknown_provider",
                response.getRedirectedUrl()
        );

        verify(googleStrategy, never()).processUser(any(OAuth2User.class));
        verifyNoInteractions(refreshTokenService);
        verifyNoInteractions(refreshCookieService);
    }

    @DisplayName("Should use matching strategy based on OAuth2 registration id")
    @Test
    void onAuthenticationSuccess_ShouldUseMatchingStrategy_BasedOnRegistrationId() throws Exception {
        // given
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        RefreshCookieService refreshCookieService = mock(RefreshCookieService.class);

        OAuth2UserStrategy googleStrategy = mock(OAuth2UserStrategy.class);
        OAuth2UserStrategy githubStrategy = mock(OAuth2UserStrategy.class);

        when(googleStrategy.getProviderName()).thenReturn("google");
        when(githubStrategy.getProviderName()).thenReturn("github");

        OAuth2LoginSuccessHandler successHandler =
                new OAuth2LoginSuccessHandler(
                        refreshTokenService,
                        refreshCookieService,
                        List.of(googleStrategy, githubStrategy),
                        TrustedFrontend.LOCAL
                );

        OAuth2User oAuth2User = createOAuth2User();
        OAuth2AuthenticationToken authentication = createAuthentication("github", oAuth2User);

        User user = User.builder()
                .idUser(2L)
                .firstname("Octo")
                .lastname("Cat")
                .email("octocat@github.placeholder.com")
                .password("password")
                .role(Role.USER)
                .build();

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(githubStrategy.processUser(oAuth2User)).thenReturn(user);
        when(refreshTokenService.createRefreshToken(user, request)).thenReturn(REFRESH_TOKEN);

        // when
        successHandler.onAuthenticationSuccess(request, response, authentication);

        // then
        assertEquals(302, response.getStatus());
        assertEquals(
                FRONTEND_URL + "/oauth2/redirect",
                response.getRedirectedUrl()
        );

        verify(githubStrategy).processUser(oAuth2User);
        verify(googleStrategy, never()).processUser(any(OAuth2User.class));
        verify(refreshTokenService).createRefreshToken(user, request);
        verify(refreshCookieService).addRefreshCookie(response, REFRESH_TOKEN);
    }

    private static OAuth2User createOAuth2User() {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of(
                        "sub", "oauth-user-id",
                        "email", "john.oauth@example.com"
                ),
                "sub"
        );
    }

    private static OAuth2AuthenticationToken createAuthentication(
            String registrationId,
            OAuth2User oAuth2User
    ) {
        return new OAuth2AuthenticationToken(
                oAuth2User,
                oAuth2User.getAuthorities(),
                registrationId
        );
    }
}
