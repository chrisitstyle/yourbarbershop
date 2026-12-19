package pl.barbershopproject.barbershop.auth.event;

/** Carries the one-time reset URL to the email listener. Keep it and the recipient out of diagnostics. */
public record PasswordResetRequestedEvent(
        String email,
        String firstname,
        String resetUrl,
        int expirationMinutes
) {
    @Override
    public String toString() {
        return "PasswordResetRequestedEvent[redacted]";
    }
}
