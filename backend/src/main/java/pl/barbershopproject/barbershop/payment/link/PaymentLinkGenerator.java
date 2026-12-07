package pl.barbershopproject.barbershop.payment.link;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Generates complete customer-facing payment links.
 *
 * <p>The generated URL points to the frontend payment page and contains
 * a signed token identifying the payment. The token is valid only for
 * the configured amount of time.</p>
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(PaymentLinkProperties.class)
public class PaymentLinkGenerator {

    private final PaymentLinkTokenService paymentLinkTokenService;
    private final Clock clock;
    private final PaymentLinkProperties paymentLinkProperties;

    /**
     * Creates a complete frontend payment link for the given payment.
     *
     * @param paymentId identifier of the payment
     * @return customer-facing payment URL containing a signed token
     */
    public String createLink(Long paymentId) {
        Objects.requireNonNull(
                paymentId,
                "Payment ID nie może być null"
        );

        Instant expiresAt = Instant.now(clock)
                .plus(paymentLinkProperties.linkValidity());

        String token = paymentLinkTokenService.createToken(
                paymentId,
                expiresAt
        );

        return UriComponentsBuilder
                .fromUriString(paymentLinkProperties.linkUrl())
                .pathSegment(token)
                .build()
                .toUriString();
    }
}
