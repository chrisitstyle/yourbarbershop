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
        @Schema(description = "Selected service ID", example = "3") long offerId,
        @Schema(description = "Salon month in yyyy-MM format", example = "2027-08") String month,
        @Schema(description = "Salon time zone", example = "Europe/Warsaw") String timeZone,
        @Schema(description = "All days of the month in chronological order") List<Day> days,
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
    public record Day(
            @Schema(description = "Day in Europe/Warsaw", example = "2027-08-17") LocalDate date,
            @Schema(description = "PAST: before today. CLOSED: salon closed. FULL: no start available. LIMITED: one or "
                    + "two separate visits fit. AVAILABLE: at least three separate visits fit", example = "AVAILABLE")
            Status status,
            @Schema(description = "Number of available starts, including overlapping alternatives", example = "24")
            int availableStartCount
    ) {}

    /**
     * Result of an optional search that can extend beyond the displayed month.
     *
     * @param searchedFrom first day searched, inclusive
     * @param searchedThrough last day of the search window, inclusive
     * @param slot earliest available start, explicitly null if the window contains none
     */
    @Schema(requiredProperties = {"searchedFrom", "searchedThrough", "slot"})
    public record NextAvailability(
            @Schema(description = "First day searched, inclusive", example = "2027-08-10") LocalDate searchedFrom,
            @Schema(description = "Last day searched, inclusive", example = "2027-11-07") LocalDate searchedThrough,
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
