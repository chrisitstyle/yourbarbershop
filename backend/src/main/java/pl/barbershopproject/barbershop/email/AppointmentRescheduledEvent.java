package pl.barbershopproject.barbershop.email;

import java.time.LocalDateTime;

public record AppointmentRescheduledEvent(String email, String service, LocalDateTime previous, LocalDateTime start) {
    /** Keeps sensitive fields out of diagnostic representations without changing serialization. */
    @Override
    public String toString() {
        return "AppointmentRescheduledEvent[redacted]";
    }
}
