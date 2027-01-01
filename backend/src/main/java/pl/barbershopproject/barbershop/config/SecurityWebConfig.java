package pl.barbershopproject.barbershop.config;

import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.CorsFilter;
import pl.barbershopproject.barbershop.auth.oauth2.OAuth2LoginSuccessHandler;
import pl.barbershopproject.barbershop.user.Role;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityWebConfig {

    // Only OAuth2 stores authorization requests in the HTTP session. Both providers use GET redirects.
    private static final RequestMatcher OAUTH_SESSION_WRITES = new AndRequestMatcher(
            CsrfFilter.DEFAULT_CSRF_MATCHER,
            new OrRequestMatcher(pathPattern("/oauth2/**"), pathPattern("/login/oauth2/**")));

    private final JwtAuthFilter jwtAuthFilter;
    private final AuthenticationProvider authenticationProvider;
    private final OAuth2LoginSuccessHandler oAuth2LoginSuccessHandler;
    private final TrustedFrontend frontend;

    /**
     * Browser credential changes use strict source checks after CORS. OAuth callbacks
     * use session-bound state. Other privileged operations require explicit bearer
     * credentials, signed payment links or a verified Stripe signature. Public guest
     * operations do not inherit authority from a browser session.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) {
        http
                .csrf(csrf -> csrf.requireCsrfProtectionMatcher(OAUTH_SESSION_WRITES))
                .logout(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .addFilterAfter(new TrustedOriginFilter(frontend), CorsFilter.class)
                .authorizeHttpRequests(authorizeRequests ->
                        authorizeRequests
                                // Access is decided on the original request. The container's error dispatch has no
                                // identity, so without this rule every error becomes an empty 401.
                                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                                .requestMatchers(
                                        "/register",
                                        "/login",
                                        "/login/email-code/**",
                                        "/auth/refresh",
                                        "/auth/logout",
                                        "/forgot-password",
                                        "/reset-password**",
                                        "/oauth2/**",
                                        "/login/oauth2/**"
                                ).permitAll()
                                .requestMatchers(HttpMethod.POST, "/stripe/webhook").permitAll()
                                .requestMatchers(HttpMethod.GET, "/payments/link/hold", "/payments/link/*/status").permitAll()
                                .requestMatchers(HttpMethod.POST, "/payments/link/**").permitAll()
                                // Users endpoints
                                .requestMatchers(HttpMethod.GET, "/users/me").authenticated()
                                .requestMatchers(HttpMethod.POST, "/users").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.GET, "/users").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.GET, "/users/**").authenticated()
                                .requestMatchers(HttpMethod.PUT, "/users/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.DELETE, "/users/**").hasAuthority(Role.ADMIN.toString())
                                // Offers endpoints
                                .requestMatchers(HttpMethod.POST, "/offers").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.GET, "/appointments/availability").permitAll()
                                .requestMatchers(HttpMethod.GET, "/appointments/availability/monthly").permitAll()
                                .requestMatchers(HttpMethod.GET, "/offers", "/offers/**").permitAll()
                                .requestMatchers(HttpMethod.PUT, "/offers/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.DELETE, "/offers/**").hasAuthority(Role.ADMIN.toString())
                                // Orders endpoints
                                .requestMatchers(HttpMethod.POST, "/orders").authenticated()
                                .requestMatchers(HttpMethod.GET, "/orders", "/orders/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.PUT, "/orders/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.DELETE, "/orders/**").hasAuthority(Role.ADMIN.toString())
                                // Guestorders endpoints
                                .requestMatchers(HttpMethod.POST, "/guestorders").permitAll()
                                .requestMatchers(HttpMethod.GET, "/guestorders", "/guestorders/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.PUT, "/guestorders/**").hasAuthority(Role.ADMIN.toString())
                                .requestMatchers(HttpMethod.DELETE, "/guestorders/**").hasAuthority(Role.ADMIN.toString())
                                // Email endpoints
                                .requestMatchers("/send-email").hasAuthority(Role.ADMIN.toString())

                                .requestMatchers("/admin/**").hasAuthority(Role.ADMIN.toString())

                                .anyRequest().authenticated()
                )
                .sessionManagement(sessionManagement ->
                        sessionManagement
                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationProvider(authenticationProvider)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .oauth2Login(oauth2 -> oauth2
                        .failureUrl(frontend.origin() + "/login?error=social_login_failed")

                        .successHandler(oAuth2LoginSuccessHandler))

                .exceptionHandling(exception -> exception
                        // Setting the status directly keeps the 403 body empty, without an error dispatch.
                        .accessDeniedHandler((_, response, _) -> response.setStatus(HttpStatus.FORBIDDEN.value()))
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));

        return http.build();
    }
}
