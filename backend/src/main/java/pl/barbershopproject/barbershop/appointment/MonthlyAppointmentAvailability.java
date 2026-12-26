package pl.barbershopproject.barbershop.appointment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/** Public calendar summary; counts describe starts, not independent appointments. */
public record MonthlyAppointmentAvailability(long offerId, String month, String timeZone, List<Day> days,
        @JsonInclude(JsonInclude.Include.NON_NULL) NextAvailability nextAvailability) {
    public record Day(LocalDate date, Status status, int availableStartCount) {}
    public record NextAvailability(LocalDate searchedFrom, LocalDate searchedThrough,
                                   @JsonInclude(JsonInclude.Include.ALWAYS) Start slot) {}
    public record Start(LocalDate date, String time) {}
    public enum Status { PAST, CLOSED, FULL, LIMITED, AVAILABLE }
}
