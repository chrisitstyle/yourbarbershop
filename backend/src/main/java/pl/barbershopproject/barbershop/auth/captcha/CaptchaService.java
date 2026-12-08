package pl.barbershopproject.barbershop.auth.captcha;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import pl.barbershopproject.barbershop.auth.exception.InvalidCaptchaException;

@Service
@RequiredArgsConstructor
public class CaptchaService {

    private final RestClient restClient;
    private final RecaptchaProperties recaptchaProperties;

    public void verify(String captchaToken) {
        if (captchaToken == null || captchaToken.isBlank()) {
            throw new InvalidCaptchaException("Token CAPTCHA jest pusty.");
        }

        String url = recaptchaProperties.verifyUrl() + "?secret=" + recaptchaProperties.secret() + "&response=" + captchaToken;

        CaptchaResponse response = restClient.post()
                .uri(url)
                .retrieve()
                .body(CaptchaResponse.class);

        if (response == null || !response.isSuccess()) {
            throw new InvalidCaptchaException("Weryfikacja CAPTCHA nie powiodła się.");
        }
    }
}