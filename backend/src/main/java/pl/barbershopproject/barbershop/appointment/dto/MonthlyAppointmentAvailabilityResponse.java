package pl.barbershopproject.barbershop.appointment.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * Customer calendar for one month and one service.
 *
 * @param offerId selected service ID
 * @param month salon month in yyyy-MM format
 * @param timeZone salon time zone ID
 * @param days all calendar days in chronological order
 * @param nextAvailability nearest-start search result, omitted when no search was requested
 */
@Schema(name = "MonthlyAppointmentAvailability",
        requiredProperties = {"offerId", "month", "timeZone", "days"})
public record MonthlyAppointmentAvailabilityResponse(
        long offerId, String month, String timeZone, List<Day> days,
        @JsonInclude(JsonInclude.Include.NON_NULL) NextAvailability nextAvailability
) {
    /**
     * Availability for one salon day.
     *
     * @param date salon-local day
     * @param status classification based on the number of non-overlapping visits that fit
     * @param availableStartCount number of available starts, including overlapping alternatives
     */
    @Schema(requiredProperties = {"date", "status", "availableStartCount"})
    public record Day(LocalDate date, Status status, int availableStartCount) {}

    /**
     * Result of an optional search that can extend beyond the displayed month.
     *
     * @param searchedFrom first day searched, inclusive
     * @param searchedThrough last day of the search window, inclusive
     * @param slot earliest available start, explicitly null if the window contains none
     */
    @Schema(requiredProperties = {"searchedFrom", "searchedThrough", "slot"})
    public record NextAvailability(
            LocalDate searchedFrom, LocalDate searchedThrough,
            @JsonInclude(JsonInclude.Include.ALWAYS) AppointmentStartResponse slot
    ) {}

    /** Calendar state for the selected service, including its technical buffer. */
    public enum Status {
        /** Before the current salon day. */
        PAST,
        /** The salon is closed. */
        CLOSED,
        /** The salon is open but no start is available. */
        FULL,
        /** One or two non-overlapping visits fit. */
        LIMITED,
        /** At least three non-overlapping visits fit. */
        AVAILABLE
    }
}
