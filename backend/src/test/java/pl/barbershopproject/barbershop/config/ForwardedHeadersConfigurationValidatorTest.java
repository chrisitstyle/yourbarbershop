package pl.barbershopproject.barbershop.config;

import org.apache.catalina.util.NetMaskSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.net.UnknownHostException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Compares the accepted proxy lists with their interpretation by the embedded Tomcat version. */
class ForwardedHeadersConfigurationValidatorTest {

    private static final String INTERNAL_PROXIES_PROPERTY = "server.tomcat.remoteip.internal-proxies";

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "192.0.2.10/32                    | 192.0.2.10          | 192.0.2.11",
            "192.0.2.10/31                    | 192.0.2.11          | 192.0.2.12",
            "192.0.2.10/32, 198.51.100.0/24   | 198.51.100.255      | 198.51.101.0",
            "2001:db8::10/128                 | 2001:db8:0:0::10    | 2001:db8::11",
            "2001:db8::/64                    | 2001:db8::ffff      | 2001:db8:0:1::",
            "192.0.2.10/32,2001:db8::10/128   | 2001:DB8::10        | ::ffff:192.0.2.11",
            "::ffff:192.0.2.10/32             | 192.0.2.10          | 192.0.2.11",
            "128.0.0.0/1                      | 255.255.255.255     | 127.255.255.255"
    })
    void acceptedRangesMatchTheSameAddressesInTomcat(String proxyCidrs, String proxyAddress, String otherAddress)
            throws UnknownHostException {
        assertThatCode(() -> validateNativeStrategy(proxyCidrs, EnvironmentProfile.PROD)).doesNotThrowAnyException();

        NetMaskSet tomcatProxies = NetMaskSet.parse(proxyCidrs);
        assertThat(tomcatProxies.contains(proxyAddress)).isTrue();
        assertThat(tomcatProxies.contains(otherAddress)).isFalse();
    }

    /** Includes values that Tomcat accepts with another meaning: regular expressions, host names and ports. */
    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "192.0.2.10", "192.0.2.10,192.0.2.11", "192\\.0\\.2\\.10", ".*", "localhost/32",
            "/32", "192.0.2.10/", "192.0.2.10/33", "192.0.2.10/-1", "192.0.2.10/x", "192.0.2.10 /32", "192.0.2.10/32/1",
            "192.0.2.300/32", "2001:db8::10/129", "::ffff:192.0.2.10/128", "192.0.2.10/32,", ",192.0.2.10/32",
            "192.0.2.10/32,,192.0.2.11/32", "192.0.2.10/32,192.0.2.11", "192.0.2.10/32;8080", "0.0.0.0/0", "::/0",
            "192.0.2.10/32,0.0.0.0/0", "${UNRESOLVED}"})
    void rejectsOtherValues(String proxyCidrs) {
        assertThatThrownBy(() -> validateNativeStrategy(proxyCidrs, EnvironmentProfile.PROD))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(INTERNAL_PROXIES_PROPERTY);
    }

    @ParameterizedTest
    @EnumSource(EnvironmentProfile.class)
    void everyProfileRequiresProxiesForTheNativeStrategy(EnvironmentProfile profile) {
        assertThatThrownBy(() -> validateNativeStrategy("", profile))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(INTERNAL_PROXIES_PROPERTY);
        assertThatCode(() -> validateNativeStrategy("192.0.2.10/32", profile)).doesNotThrowAnyException();
    }

    private static void validateNativeStrategy(String proxyCidrs, EnvironmentProfile profile) {
        Binder binder = new Binder(new MapConfigurationPropertySource(Map.of(
                "server.forward-headers-strategy", "native", INTERNAL_PROXIES_PROPERTY, proxyCidrs)));
        ForwardedHeadersConfigurationValidator.validateForwardedHeadersConfiguration(binder, profile);
    }
}
