package pl.barbershopproject.barbershop.integration.error;

/** Identity presented by a test client in the Authorization header. */
enum ClientCredential {
    ANONYMOUS,
    INVALID_JWT,
    USER,
    ADMIN
}
