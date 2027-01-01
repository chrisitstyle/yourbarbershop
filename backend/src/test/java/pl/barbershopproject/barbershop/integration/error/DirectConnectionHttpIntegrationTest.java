package pl.barbershopproject.barbershop.integration.error;

import org.springframework.test.context.TestPropertySource;

/** Covers the default configuration, in which clients connect without a reverse proxy. */
@TestPropertySource(properties = {
        "server.forward-headers-strategy=none",
        "server.tomcat.remoteip.internal-proxies="
})
class DirectConnectionHttpIntegrationTest extends AbstractIgnoredForwardedHeadersTest {
}
