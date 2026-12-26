package pl.barbershopproject.barbershop.appointment;

import java.time.LocalDate;
import java.util.List;

/** Public calendar summary; counts describe starts, not independent appointments. */
public record MonthlyAppointmentAvailability(long offerId, String month, String timeZone, List<Day> days) {
    public record Day(LocalDate date, Status status, int availableStartCount) {}
    public enum Status { PAST, CLOSED, FULL, LIMITED, AVAILABLE }
}
