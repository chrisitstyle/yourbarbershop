package pl.barbershopproject.barbershop.appointment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse;

import java.time.LocalDate;
import java.time.YearMonth;

@RestController
@RequiredArgsConstructor
public class AppointmentController {
    private final AppointmentAvailabilityService availability;

    /**
     * @param offerId service to book
     * @param month salon month up to and including December of next year
     * @param includeNext search at most 90 days from today in the current salon month
     * @return counts and capacity for each day, plus the optional nearest start
     */
    @Operation(summary = "Monthly public availability summary for one service",
            description = "From the current salon month through December of next year, inclusive. "
                    + "The optional nearest-start search covers up to 90 days including today.")
    @ApiResponse(responseCode = "200", description = "Daily availability counts and statuses")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/appointments/availability/monthly")
    public MonthlyAppointmentAvailabilityResponse monthlyAvailability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(defaultValue = "false") boolean includeNext) {
        return availability.monthlyAvailability(offerId, month, includeNext);
    }

    /**
     * @param offerId selected service
     * @param date salon-local day through December 31 of next year in Europe/Warsaw, inclusive
     * @return customer starts rechecked at booking time
     */
    @Operation(summary = "List salon-local starts for a service. Availability is rechecked when booking.",
            description = "Available through December 31 of next year in Europe/Warsaw, inclusive.")
    @ApiResponse(responseCode = "200", description = "Public quarter-hour starts")
    @ApiResponse(responseCode = "400", description = "Invalid request or date beyond December 31 of next year in Europe/Warsaw")
    @GetMapping("/appointments/availability")
    public AppointmentAvailabilityResponse availability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return availability.availability(offerId, date);
    }
}
