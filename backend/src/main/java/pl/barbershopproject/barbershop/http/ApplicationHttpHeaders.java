package pl.barbershopproject.barbershop.http;

import org.springframework.http.HttpHeaders;

/** Names of HTTP headers shared by several components and not defined in Spring's {@link HttpHeaders}. */
public final class ApplicationHttpHeaders {

    /** Response header with the number of matching items on all pages of a list. */
    public static final String TOTAL_COUNT = "X-Total-Count";

    /** Request header with a key that lets a client, or this application calling Stripe, repeat a request safely. */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private ApplicationHttpHeaders() {
    }
}
