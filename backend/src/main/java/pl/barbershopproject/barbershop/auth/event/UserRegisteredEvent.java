package pl.barbershopproject.barbershop.auth.event;

public record UserRegisteredEvent(
        String email,
        String firstname
) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "UserRegisteredEvent[redacted]";
    }
}
