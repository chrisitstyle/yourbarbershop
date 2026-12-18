package pl.barbershopproject.barbershop.integration.auth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthCsrfIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://yourbarbershop.vercel.app";
    private static final String COOKIE = "refresh_token";

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login", "/register", "/login/email-code/verify", "/auth/logout", "/auth/refresh"})
    void rejectsMissingSourceBeforeProcessing(String path) throws Exception {
        var request = post(path);
        if (path.equals("/auth/refresh")) {
            request.cookie(new Cookie(COOKIE, "unknown"));
        }
        mvc.perform(request)
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "", "malformed", ORIGIN + "/", ORIGIN + ".example", ORIGIN + ":8443",
            "http://yourbarbershop.vercel.app", "https://preview.vercel.app", "http://localhost:3000"})
    void neverFallsBackToTrustedRefererWhenOriginPresent(String origin) throws Exception {
        mvc.perform(post("/auth/logout").header("Origin", origin).header("Referer", ORIGIN + "/"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not a url", "/path", ORIGIN + "@example.org/", ORIGIN + ".example/",
            ORIGIN + ":8080/", "http://yourbarbershop.vercel.app/", ORIGIN + "/#fragment"})
    void rejectsMalformedOrUntrustedReferer(String referer) throws Exception {
        mvc.perform(post("/auth/logout").header("Referer", referer)).andExpect(status().isForbidden());
    }

    @Test
    void crossSiteLoginCannotInstallRefreshCookie() throws Exception {
        mvc.perform(post("/login").header("Origin", "http://localhost:3000").contentType("application/json")
                        .content("""
                                {"email":"admin@test.com","password":"test1234"}
                                """))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void rejectsAmbiguousHeadersEvenWhenFirstValueIsTrusted() throws Exception {
        mvc.perform(post("/auth/logout").header("Origin", ORIGIN, "https://example.org"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").header("Referer", ORIGIN, "https://example.org"))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowsCredentialedPreflightOnlyForTrustedFrontend() throws Exception {
        mvc.perform(options("/auth/refresh").header("Origin", ORIGIN)
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mvc.perform(options("/auth/refresh").header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/oauth2/authorization/google", "/login/oauth2/code/github"})
    void unsafeOAuthRequestsCannotReplaceOrConsumePendingAuthorization(String path) throws Exception {
        var session = new MockHttpSession();
        var redirect = mvc.perform(get("/oauth2/authorization/github").session(session))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        var encoded = UriComponentsBuilder.fromUriString(redirect).build(true).getQueryParams().getFirst("state");
        String state = UriUtils.decode(encoded, java.nio.charset.StandardCharsets.UTF_8);
        var repository = new HttpSessionOAuth2AuthorizationRequestRepository();
        var request = get("/").session(session).param("state", state).buildRequest(context.getServletContext());
        var pending = repository.loadAuthorizationRequest(request);
        assertThat(pending).isNotNull();
        mvc.perform(post(path).session(session).param("state", pending.getState()).param("error", "access_denied"))
                .andExpect(status().isForbidden()).andExpect(cookie().doesNotExist(COOKIE));
        assertThat(repository.loadAuthorizationRequest(request)).isSameAs(pending);
    }

    @ParameterizedTest
    @ValueSource(strings = {"github", "google"})
    void oauthCallbackRequiresMatchingSessionState(String provider) throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/oauth2/authorization/" + provider).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", org.hamcrest.Matchers.containsString("state=")));
        mvc.perform(get("/login/oauth2/code/" + provider).session(session)
                        .param("state", "unmatched").param("code", "unused"))
                .andExpect(redirectedUrl(ORIGIN + "/login?error=social_login_failed"))
                .andExpect(cookie().doesNotExist(COOKIE));
    }

    @Test
    void refreshCookieCannotAuthenticateBearerEndpoints() throws Exception {
        mvc.perform(get("/users/me").cookie(new Cookie(COOKIE, "unknown"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/users/me").header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
    }

    @Test
    void defaultLogoutCannotInvalidateOAuthSession() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/logout").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void rejectedRequestsLeaveCookieUsableUntilTrustedRotationAndLogout() throws Exception {
        var login = mvc.perform(post("/login").header("Origin", ORIGIN).contentType("application/json")
                        .content("""
                                {"email":"admin@test.com","password":"test1234"}
                                """))
                .andExpect(status().isOk()).andExpect(cookie().httpOnly(COOKIE, true))
                .andExpect(cookie().path(COOKIE, "/auth")).andReturn().getResponse().getCookie(COOKIE);
        assertThat(login).isNotNull();
        mvc.perform(post("/auth/refresh").cookie(login))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/auth/logout").cookie(login).header("Referer", "https://untrusted.example/"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
        var rotated = mvc.perform(post("/auth/refresh").cookie(login).header("Referer", ORIGIN + "/account?x=1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn().getResponse().getCookie(COOKIE);
        assertThat(rotated).isNotNull();
        mvc.perform(post("/auth/refresh").cookie(login).header("Origin", ORIGIN))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/logout").cookie(rotated).header("Origin", ORIGIN))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge(COOKIE, 0));
        mvc.perform(post("/auth/refresh").cookie(rotated).header("Origin", ORIGIN))
                .andExpect(status().isUnauthorized());
    }
}
