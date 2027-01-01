package pl.barbershopproject.barbershop.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

/** Checks which reverse proxies may report the client address, scheme and host in forwarded headers. */
final class ForwardedHeadersConfigurationValidator {

    private static final String FORWARD_HEADERS_STRATEGY_PROPERTY = "server.forward-headers-strategy";
    private static final String INTERNAL_PROXIES_PROPERTY = "server.tomcat.remoteip.internal-proxies";
    private static final String TRUSTED_PROXIES_PROPERTY = "server.tomcat.remoteip.trusted-proxies";

    private ForwardedHeadersConfigurationValidator() {
    }

    /**
     * Requires an explicit list of trusted proxies for the native strategy in every profile. In prod, also rejects
     * the remaining strategies except none, and proxy settings without the native strategy.
     *
     * @param binder resolves effective settings including command-line overrides
     * @param profile sole active environment
     * @throws IllegalStateException if forwarded headers could be accepted from an unspecified sender
     */
    static void validateForwardedHeadersConfiguration(Binder binder, EnvironmentProfile profile) {
        ForwardHeadersStrategy strategy = binder
                .bind(FORWARD_HEADERS_STRATEGY_PROPERTY, ForwardHeadersStrategy.class).orElse(null);
        if (strategy == ForwardHeadersStrategy.NATIVE) {
            validateTrustedProxyRanges(INTERNAL_PROXIES_PROPERTY, configuredValue(binder, INTERNAL_PROXIES_PROPERTY));
            String additionalProxyCidrs = configuredValue(binder, TRUSTED_PROXIES_PROPERTY);
            if (!additionalProxyCidrs.isBlank()) {
                validateTrustedProxyRanges(TRUSTED_PROXIES_PROPERTY, additionalProxyCidrs);
            }
        } else if (profile == EnvironmentProfile.PROD) {
            validateProductionWithoutProxy(binder, strategy);
        }
    }

    /**
     * Without the native strategy, the header settings would still make Tomcat read forwarded headers. The proxy
     * lists would have no effect, so all clients behind the proxy would share request limits.
     */
    private static void validateProductionWithoutProxy(Binder binder, @Nullable ForwardHeadersStrategy strategy) {
        if (strategy != ForwardHeadersStrategy.NONE) {
            throw new IllegalStateException("In prod set " + FORWARD_HEADERS_STRATEGY_PROPERTY + " to none or native.");
        }

        for (String propertyName : List.of(INTERNAL_PROXIES_PROPERTY, TRUSTED_PROXIES_PROPERTY,
                "server.tomcat.remoteip.remote-ip-header", "server.tomcat.remoteip.protocol-header")) {
            if (!configuredValue(binder, propertyName).isBlank()) {
                throw new IllegalStateException("In prod remove " + propertyName + " or set "
                        + FORWARD_HEADERS_STRATEGY_PROPERTY + " to native.");
            }
        }
    }

    /** Checks every entry, because Tomcat reads a list without any prefix length as one regular expression. */
    private static void validateTrustedProxyRanges(String propertyName, String proxyCidrs) {
        boolean allValid = Arrays.stream(proxyCidrs.split(",", -1)).map(String::trim)
                .allMatch(ForwardedHeadersConfigurationValidator::isValidProxyCidr);
        if (!allValid) {
            throw new IllegalStateException("Set " + propertyName + " to a comma-separated list of proxy addresses "
                    + "in CIDR notation, such as 192.0.2.10/32 or 2001:db8::10/128. A /0 range is not allowed.");
        }
    }

    /**
     * Accepts an IP address literal with a prefix length from 1 to the address length in bits. Host names are
     * rejected without a DNS lookup, which Tomcat would perform.
     */
    private static boolean isValidProxyCidr(String proxyCidr) {
        String[] cidrParts = proxyCidr.split("/", -1);
        if (cidrParts.length != 2) {
            return false;
        }

        try {
            int addressBitLength = InetAddress.ofLiteral(cidrParts[0]).getAddress().length * Byte.SIZE;
            int prefixLength = Integer.parseInt(cidrParts[1]);
            return prefixLength > 0 && prefixLength <= addressBitLength;
        } catch (IllegalArgumentException _) {
            return false;
        }
    }

    private static String configuredValue(Binder binder, String propertyName) {
        return binder.bind(propertyName, String.class).orElse("");
    }
}
