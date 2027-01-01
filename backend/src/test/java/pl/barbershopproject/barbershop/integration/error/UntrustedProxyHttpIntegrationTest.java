package pl.barbershopproject.barbershop.integration.error;

import org.springframework.test.context.TestPropertySource;

/** Covers requests that bypass the configured reverse proxy or come from another one. */
@TestPropertySource(properties = {
        "server.forward-headers-strategy=native",
        "server.tomcat.remoteip.internal-proxies=192.0.2.10/32,2001:db8::10/128"
})
class UntrustedProxyHttpIntegrationTest extends AbstractIgnoredForwardedHeadersTest {
}
