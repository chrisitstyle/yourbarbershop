package pl.barbershopproject.barbershop.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicUrlValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"https://payments.example/payment", "https://localhost.example.com",
            "HTTPS://example.org:8443/path", "https://203.0.113.1", "https://[2001:db8::1]",
            "https://10.1.2.3", "https://192.168.10.1", "https://[fd00::1]"})
    void acceptsHttpsDestinationsWithoutResolvingNames(String url) {
        assertThatNoException().isThrownBy(() -> PublicUrlValidator.requireBase("PAYMENT_LINK_URL", url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not a URL", "https:invalid", "/payment", "//example.org", "http://example.org",
            "https://user@example.org", "https://example.org:65536", "https://example.org:0", "https://example.org:",
            "https://localhost", "https://LOCALHOST.", "https://app.localhost.", "https://127.0.0.1",
            "https://127.23.45.67", "https://127.0.0.1.", "https://0.0.0.0", "https://[::1]",
            "https://[0:0:0:0:0:0:0:1]", "https://[::ffff:127.0.0.1]", "https://[::]", "https://[::1%25lo]",
            "https://127.1", "https://2130706433", "https://0177.0.0.1", "https://0x7f000001",
            "https://127.0.0.1@example.org", "https://%6cocalhost", "https://example.org\\@localhost"})
    void rejectsUnsafePublicLocations(String url) {
        assertThatThrownBy(() -> PublicUrlValidator.requireHttps("FRONTEND_URL", url))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FRONTEND_URL").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://shop.example/", "https://shop.example?ref=1", "https://shop.example/#target"})
    void rejectsAmbiguousBases(String url) {
        assertThatThrownBy(() -> PublicUrlValidator.requireBase("PUBLIC_BACKEND_URL", url))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PUBLIC_BACKEND_URL");
    }

    @Test
    void permitsQueryParametersOnCompleteCheckoutRedirects() {
        var url = PublicUrlValidator.requireHttps("STRIPE_SUCCESS_URL", "https://shop.example/success?ref=1");
        assertThat(url.getQuery()).isEqualTo("ref=1");
    }
}
