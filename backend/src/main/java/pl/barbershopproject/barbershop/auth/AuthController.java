package pl.barbershopproject.barbershop.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.annotation.RateLimited;
import pl.barbershopproject.barbershop.auth.exception.InvalidRefreshTokenException;
import pl.barbershopproject.barbershop.auth.otp.EmailLoginCodeRequest;
import pl.barbershopproject.barbershop.auth.otp.EmailLoginCodeService;
import pl.barbershopproject.barbershop.auth.otp.EmailLoginCodeVerifyRequest;
import pl.barbershopproject.barbershop.auth.refresh.RefreshCookieService;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenRotation;
import pl.barbershopproject.barbershop.auth.refresh.RefreshTokenService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import static pl.barbershopproject.barbershop.config.OpenApiConfig.REFRESH_COOKIE_HEADER;
import static pl.barbershopproject.barbershop.config.OpenApiConfig.REFRESH_COOKIE_SECURITY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_CREDENTIALS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_LOGIN_CODE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_RESET_TOKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_EMAIL;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_REFRESH_TOKEN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PASSWORD_TOO_LONG;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.REJECTED_CAPTCHA;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_UNAUTHORIZED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.TOO_SHORT_NEW_PASSWORD;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.EMAIL_ALREADY_USED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_BODY;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.INVALID_BODY_OR_CAPTCHA;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.UNEXPECTED_FAILURE;

@RestController
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Registration, sign-in, session refresh, sign-out and password recovery")
public class AuthController {

    private final AuthService authService;
    private final EmailLoginCodeService emailLoginCodeService;
    private final RefreshTokenService refreshTokenService;
    private final RefreshCookieService refreshCookieService;
    private final JwtService jwtService;

    @Operation(summary = "Register a new user")
    @ApiResponse(responseCode = "200", description = "Successfully registered",
            headers = @Header(name = HttpHeaders.SET_COOKIE, ref = REFRESH_COOKIE_HEADER))
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), a rejected CAPTCHA or a "
            + "password longer than 72 bytes (ErrorDTO), or a missing or malformed JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_EMAIL),
                            @ExampleObject(name = "Rejected CAPTCHA", value = REJECTED_CAPTCHA),
                            @ExampleObject(name = "Password too long", value = PASSWORD_TOO_LONG),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "422", ref = EMAIL_ALREADY_USED)
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @SecurityRequirements()
    @TrustedOriginDocumentation
    @RateLimited(limit = 3, timeWindowSeconds = 3600)
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(
            @RequestBody @Valid RegisterRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse
    ) {
        AuthResult result = authService.register(request);
        return issueLoginResponse(result, servletRequest, servletResponse);
    }

    @Operation(summary = "Log in with an email address and password")
    @ApiResponse(responseCode = "200", description = "Successfully logged in",
            headers = @Header(name = HttpHeaders.SET_COOKIE, ref = REFRESH_COOKIE_HEADER))
    @ApiResponse(responseCode = "400", ref = INVALID_BODY)
    @ApiResponse(responseCode = "401", description = "Invalid email or password, including a password longer than "
            + "72 bytes in UTF-8 (text in Polish), or a rejected optional bearer token (StandardError)",
            content = {
                @Content(mediaType = MediaType.TEXT_PLAIN_VALUE,
                    schema = @Schema(implementation = String.class),
                    examples = @ExampleObject(name = "Invalid credentials", value = INVALID_CREDENTIALS)),
                @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = StandardError.class),
                    examples = @ExampleObject(name = "Rejected token", value = STANDARD_UNAUTHORIZED))
            })
    @SecurityRequirements()
    @TrustedOriginDocumentation
    @RateLimited(timeWindowSeconds = 300)
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @RequestBody @Valid AuthRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse
    ) {
        AuthResult result = authService.authenticate(request);
        return issueLoginResponse(result, servletRequest, servletResponse);
    }

    @Operation(summary = "Request a one-time login code via email")
    @ApiResponse(responseCode = "200", description = "Request accepted, whether or not the account exists",
            content = @Content(mediaType = MediaType.TEXT_PLAIN_VALUE, schema = @Schema(type = "string"),
                    examples = @ExampleObject(name = "Message",
                            value = "Jeśli konto istnieje, kod zostanie wysłany na podany adres e-mail.")))
    @ApiResponse(responseCode = "400", ref = INVALID_BODY)
    @PublicAccessDocumentation
    @SecurityRequirements()
    @RateLimited(limit = 3, timeWindowSeconds = 900)
    @PostMapping("/login/email-code/request")
    public ResponseEntity<String> requestEmailLoginCode(
            @RequestBody @Valid EmailLoginCodeRequest request
    ) {
        emailLoginCodeService.requestCode(request);
        return ResponseEntity.ok(
                "Jeśli konto istnieje, kod zostanie wysłany na podany adres e-mail."
        );
    }

    @Operation(summary = "Verify a one-time code and log in")
    @ApiResponse(responseCode = "200", description = "Successfully logged in",
            headers = @Header(name = HttpHeaders.SET_COOKIE, ref = REFRESH_COOKIE_HEADER))
    @ApiResponse(responseCode = "400", ref = INVALID_BODY)
    @ApiResponse(responseCode = "401", description = "Invalid or expired code (ErrorDTO), or a rejected optional "
            + "bearer token (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid or expired code", value = INVALID_LOGIN_CODE),
                            @ExampleObject(name = "Rejected token", value = STANDARD_UNAUTHORIZED)
                    }))
    @SecurityRequirements()
    @TrustedOriginDocumentation
    @RateLimited(timeWindowSeconds = 900)
    @PostMapping("/login/email-code/verify")
    public ResponseEntity<AuthResponse> verifyEmailLoginCode(
            @RequestBody @Valid EmailLoginCodeVerifyRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse
    ) {
        AuthResult result = emailLoginCodeService.verifyCode(request);
        return issueLoginResponse(result, servletRequest, servletResponse);
    }

    @Operation(summary = "Refresh the access token",
            description = "Requires a valid refresh token cookie and replaces it. The request source is checked "
                    + "only when the cookie is sent. Without the cookie the response is 401, not 403.")
    @ApiResponse(responseCode = "200", description = "New access token issued and refresh token rotated",
            headers = @Header(name = HttpHeaders.SET_COOKIE, ref = REFRESH_COOKIE_HEADER))
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired refresh token (ErrorDTO), or a "
            + "rejected optional bearer token (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Missing refresh token", value = MISSING_REFRESH_TOKEN),
                            @ExampleObject(name = "Rejected token", value = STANDARD_UNAUTHORIZED)
                    }))
    @SecurityRequirement(name = REFRESH_COOKIE_SECURITY)
    @TrustedOriginDocumentation
    @PostMapping("/auth/refresh")
    public ResponseEntity<AuthResponse> refresh(
            HttpServletRequest request,
            HttpServletResponse response,
            @Parameter(hidden = true)
            @CookieValue(name = RefreshCookieService.REFRESH_COOKIE_NAME, required = false)
            String refreshToken
    ) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new InvalidRefreshTokenException("Missing refresh token");
        }

        RefreshTokenRotation rotation = refreshTokenService.rotateRefreshToken(refreshToken, request);

        refreshCookieService.addRefreshCookie(response, rotation.newRefreshToken());

        String newAccessToken = jwtService.generateAccessToken(UserPrincipal.from(rotation.user()));

        return ResponseEntity.ok(
                new AuthResponse(
                        newAccessToken,
                        rotation.user().getIdUser(),
                        rotation.user().getRole()
                )
        );
    }

    @Operation(summary = "Log out",
            description = "Revokes the refresh token, if sent, and clears its cookie. Does not require a JWT, "
                    + "but an invalid or expired JWT in the Authorization header is rejected. "
                    + "The request source is always checked, even without the cookie.")
    @ApiResponse(responseCode = "204", description = "Logged out",
            headers = @Header(name = HttpHeaders.SET_COOKIE, required = true, schema = @Schema(type = "string"),
                    description = "Expired refresh_token cookie with Max-Age=0"))
    @PublicAccessDocumentation
    @SecurityRequirements()
    @TrustedOriginDocumentation
    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(
            HttpServletResponse response,
            @Parameter(description = "Refresh token to revoke. Logout also succeeds without it")
            @CookieValue(name = RefreshCookieService.REFRESH_COOKIE_NAME, required = false)
            String refreshToken
    ) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenService.revokeRefreshToken(refreshToken);
        }

        refreshCookieService.clearRefreshCookie(response);

        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Request a password reset")
    @ApiResponse(responseCode = "200", description = "Password reset request accepted",
            content = @Content(mediaType = MediaType.TEXT_PLAIN_VALUE, schema = @Schema(type = "string"),
                    examples = @ExampleObject(name = "Message",
                            value = "Link do resetowania hasła został wysłany na podany adres email.")))
    @ApiResponse(responseCode = "400", ref = INVALID_BODY_OR_CAPTCHA)
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @SecurityRequirements()
    @RateLimited(limit = 3, timeWindowSeconds = 900)
    @PostMapping("/forgot-password")
    public ResponseEntity<String> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.forgotPassword(request);
        return ResponseEntity.ok("Link do resetowania hasła został wysłany na podany adres email.");
    }

    @Operation(summary = "Set a new password after verifying the reset token")
    @ApiResponse(responseCode = "200", description = "Password changed",
            content = @Content(mediaType = MediaType.TEXT_PLAIN_VALUE, schema = @Schema(type = "string"),
                    examples = @ExampleObject(name = "Message", value = "Hasło zostało pomyślnie zresetowane.")))
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), different passwords, an "
            + "invalid or expired token or a password longer than 72 bytes (ErrorDTO), or a missing or malformed JSON "
            + "body (StandardError). A valid token can still be used after a rejected password",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = TOO_SHORT_NEW_PASSWORD),
                            @ExampleObject(name = "Invalid token", value = INVALID_RESET_TOKEN),
                            @ExampleObject(name = "Password too long", value = PASSWORD_TOO_LONG),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @SecurityRequirements()
    @RateLimited(timeWindowSeconds = 900)
    @PostMapping("/reset-password")
    public String resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return "Hasło zostało pomyślnie zresetowane.";
    }

    private ResponseEntity<AuthResponse> issueLoginResponse(
            AuthResult result,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String refreshToken = refreshTokenService.createRefreshToken(result.user(), request);
        refreshCookieService.addRefreshCookie(response, refreshToken);

        return ResponseEntity.ok(result.toResponse());
    }
}
