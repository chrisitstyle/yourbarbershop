package pl.barbershopproject.barbershop.config;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Each deployment trusts exactly one browser origin. Payment return URLs and
 * forwarded request headers must never expand the credentialed CORS policy.
 */
public enum TrustedFrontend {
    LOCAL("http://localhost:3000"),
    PRODUCTION("https://yourbarbershop.vercel.app");

    private final String origin;

    TrustedFrontend(String origin) {
        this.origin = origin;
    }

    public String origin() {
        return origin;
    }

    boolean trustsReferer(String value) {
        try {
            URI uri = new URI(value);
            return uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && origin.equals(uri.getScheme() + "://" + uri.getRawAuthority());
        } catch (URISyntaxException _) {
            return false;
        }
    }
}
