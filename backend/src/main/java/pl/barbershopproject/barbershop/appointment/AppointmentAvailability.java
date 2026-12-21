package pl.barbershopproject.barbershop.appointment;

import java.time.LocalDate;
import java.util.List;

/** Public availability contains no reservation details or technical buffer. */
public record AppointmentAvailability(long offerId, LocalDate date, String timeZone, int intervalMinutes,
                                      boolean closed, List<Slot> slots) {
    public record Slot(String time, boolean available) {}
}
