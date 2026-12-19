package pl.barbershopproject.barbershop.config;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Validates public HTTPS destinations syntactically, without DNS lookups during startup. */
final class PublicUrlValidator {

    private static final Pattern NUMERIC_LABEL = Pattern.compile("[0-9]+|0x[0-9a-f]*");

    private PublicUrlValidator() {
    }

    /**
     * Requires an HTTPS base to which a callback path or payment token can be appended.
     *
     * @param property safe configuration name for diagnostics
     * @param value candidate base URL
     * @throws IllegalStateException if the HTTPS check fails or the base has a query, fragment or trailing slash
     */
    static void requireBase(String property, String value) {
        URI uri = requireHttps(property, value);
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawPath().endsWith("/")) {
            throw new IllegalStateException("Configure " + property + " without a query, fragment or trailing slash.");
        }
    }

    /**
     * Rejects embedded credentials, invalid ports, localhost, loopback, unspecified addresses
     * and ambiguous IP literals. Private addresses are allowed. No DNS or reachability check is made.
     *
     * @param property safe configuration name for diagnostics
     * @param value candidate URL, excluded from error messages
     * @return the parsed absolute HTTPS URI
     * @throws IllegalStateException if the URI is malformed or violates the production URL policy
     */
    static URI requireHttps(String property, String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException _) {
            throw invalidUrl(property);
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                || uri.getRawAuthority().endsWith(":") || uri.getPort() == 0 || uri.getPort() > 65535
                || !isAllowedProductionHost(host)) {
            throw invalidUrl(property);
        }
        return uri;
    }

    private static boolean isAllowedProductionHost(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.equals("localhost") || name.endsWith(".localhost") || name.indexOf('%') >= 0) {
            return false;
        }
        // Browsers may interpret decimal, octal, hex or shortened IPv4 forms differently from Java.
        String lastLabel = name.substring(name.lastIndexOf('.') + 1);
        if (name.indexOf(':') < 0 && !NUMERIC_LABEL.matcher(lastLabel).matches()) {
            return true;
        }
        try {
            InetAddress address = InetAddress.ofLiteral(name);
            return !address.isLoopbackAddress() && !address.isAnyLocalAddress()
                    && (name.indexOf(':') >= 0 || address.getHostAddress().equals(name));
        } catch (IllegalArgumentException _) {
            return false;
        }
    }

    private static IllegalStateException invalidUrl(String property) {
        return new IllegalStateException("Configure " + property + " with an absolute HTTPS URL and a non-loopback host.");
    }
}
