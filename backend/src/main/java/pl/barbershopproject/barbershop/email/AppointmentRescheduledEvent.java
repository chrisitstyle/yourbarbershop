package pl.barbershopproject.barbershop.email;

import java.time.LocalDateTime;

public record AppointmentRescheduledEvent(String email, String service, LocalDateTime previous, LocalDateTime start) {}
