package pl.barbershopproject.barbershop.auth.captcha;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

@Validated
@ConfigurationProperties("google.recaptcha")
public record RecaptchaProperties(@NotBlank String secret, @NotNull URI verifyUrl) {
    @Override
    public String toString() {
        return "RecaptchaProperties[redacted]";
    }
}
