package pl.barbershopproject.barbershop.appointment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;

import java.time.LocalDate;
import java.time.YearMonth;

/** Public, read-only previews for a selected service in the salon time zone. */
@RestController
@RequiredArgsConstructor
public class AppointmentController {

    private final AppointmentAvailabilityService availabilityService;

    /**
     * Lists daily capacity and optionally searches beyond the displayed month.
     *
     * @param offerId service to book
     * @param month salon month up to and including December of next year
     * @param includeNext search up to 90 days including today, permitted only when requesting the current month
     * @return counts and capacity for each day, plus the optional nearest start
     * @throws IllegalArgumentException for an unsupported month or nearest-start request
     * @throws OfferNotFoundException if the service does not exist
     */
    @Operation(summary = "Get monthly appointment availability for a service",
            description = "From the current salon month through December of next year, inclusive. "
                    + "The optional nearest-start search covers up to 90 days including today.")
    @ApiResponse(responseCode = "200", description = "Daily availability counts and statuses")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @SecurityRequirements()
    @GetMapping("/appointments/availability/monthly")
    public MonthlyAppointmentAvailabilityResponse monthlyAvailability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(defaultValue = "false") boolean includeNext) {
        return availabilityService.monthlyAvailability(offerId, month, includeNext);
    }

    /**
     * Lists quarter-hour candidates, including unavailable starts.
     *
     * @param offerId selected service
     * @param date salon-local day through December 31 of next year in Europe/Warsaw, inclusive
     * @return customer starts rechecked at booking time
     * @throws IllegalArgumentException for a past day or a day beyond the booking horizon
     * @throws OfferNotFoundException if the service does not exist
     */
    @Operation(summary = "List available appointment times for a service",
            description = "Times are shown in Europe/Warsaw through December 31 of next year, inclusive. "
                    + "Availability is checked again at booking.")
    @ApiResponse(responseCode = "200", description = "Available appointment times at 15-minute intervals")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @SecurityRequirements()
    @GetMapping("/appointments/availability")
    public AppointmentAvailabilityResponse availability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return availabilityService.availability(offerId, date);
    }
}
