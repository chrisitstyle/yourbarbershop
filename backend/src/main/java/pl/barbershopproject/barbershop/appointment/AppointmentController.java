package pl.barbershopproject.barbershop.appointment;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;

@RestController
@RequiredArgsConstructor
public class AppointmentController {
    private final AppointmentAvailabilityService availability;

    @Operation(summary = "Monthly public availability summary for one service")
    @GetMapping("/appointments/availability/monthly")
    public MonthlyAppointmentAvailability monthlyAvailability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(defaultValue = "false") boolean includeNext) {
        return availability.monthlyAvailability(offerId, month, includeNext);
    }

    @Operation(summary = "List salon-local starts for a service. Availability is rechecked when booking.")
    @GetMapping("/appointments/availability")
    public AppointmentAvailability availability(
            @RequestParam @Positive long offerId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return availability.availability(offerId, date);
    }
}
