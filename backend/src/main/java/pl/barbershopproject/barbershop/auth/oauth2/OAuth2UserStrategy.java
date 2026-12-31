package pl.barbershopproject.barbershop.auth.oauth2;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import pl.barbershopproject.barbershop.user.User;

import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

/** Resolves a provider identity to a local account. */
public interface OAuth2UserStrategy {

    /**
     * Returns the provider name, e.g., "google" or "github".
     */
    String getProviderName();

    /**
     * @param oAuth2User authenticated provider identity
     * @return the existing or newly persisted account
     * @throws OAuth2AuthenticationException if the resolved email exceeds the storage limit
     */
    User processUser(OAuth2User oAuth2User);

    /**
     * Checks the resolved address, including provider-specific fallback addresses.
     * Spring Security routes authentication failures to the configured failure URL.
     *
     * @param email non-null address supplied or derived by the provider strategy
     * @return the unchanged address
     * @throws OAuth2AuthenticationException if the address exceeds the code point limit
     */
    static String requireStorableEmail(String email) {
        if (email.codePointCount(0, email.length()) > MAX_EMAIL_LENGTH) {
            throw new OAuth2AuthenticationException(new OAuth2Error("email_too_long"));
        }
        return email;
    }
}
