package pl.barbershopproject.barbershop.appointment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.dto.MonthlyAppointmentAvailabilityResponse;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.config.openapi.PublicAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.validation.Violation;

import java.time.LocalDate;
import java.time.YearMonth;

import static pl.barbershopproject.barbershop.config.TimeConfig.ISO_LOCAL_DATE_PATTERN;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.BEYOND_BOOKING_HORIZON;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.INVALID_OFFER_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAST_AVAILABILITY_DATE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PAST_AVAILABILITY_MONTH;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.OFFER_NOT_FOUND;

/** Public, read-only previews for a selected service in the salon time zone. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Appointment Availability",
        description = "Public preview of days and times available for a selected service")
public class AppointmentController {

    private final AppointmentAvailabilityService availabilityService;

    /**
     * Lists daily capacity and optionally searches beyond the displayed month.
     *
     * @param offerId service to book
     * @param month salon month up to and including December of next year
     * @param includeNext search up to 90 days including today, permitted only when requesting the current month
     * @return counts and capacity for each day, plus the optional nearest start
     * @throws InvalidAppointmentRequestException for an unsupported month or nearest-start request
     * @throws OfferNotFoundException if the service does not exist
     */
    @Operation(summary = "Get monthly appointment availability for a service",
            description = "From the current salon month through December of next year, inclusive. "
                    + "The optional nearest-start search covers up to 90 days including today.")
    @ApiResponse(responseCode = "200", description = "Daily availability counts and statuses")
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (list of violations), cannot be "
            + "read or the date is in the past or beyond December 31 of next year in Europe/Warsaw (ErrorDTO), or "
            + "a required parameter is missing (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Value out of range", value = INVALID_OFFER_ID),
                            @ExampleObject(name = "Past month", value = PAST_AVAILABILITY_MONTH),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Missing parameter", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @SecurityRequirements()
    @GetMapping("/appointments/availability/monthly")
    public MonthlyAppointmentAvailabilityResponse monthlyAvailability(
            @Parameter(description = "ID of the service to book", example = "3")
            @RequestParam @Positive long offerId,
            @Parameter(description = "Salon month in yyyy-MM format, from the current month to December of next year",
                    example = "2027-08", schema = @Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"))
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @Parameter(description = "Also find the nearest available start within 90 days including today. "
                    + "Allowed only for the current month")
            @RequestParam(defaultValue = "false") boolean includeNext) {
        return availabilityService.monthlyAvailability(offerId, month, includeNext);
    }

    /**
     * Lists quarter-hour candidates, including unavailable starts.
     *
     * @param offerId selected service
     * @param date salon-local day through December 31 of next year in Europe/Warsaw, inclusive
     * @return customer starts rechecked at booking time
     * @throws InvalidAppointmentRequestException for a past day or a day beyond the booking horizon
     * @throws OfferNotFoundException if the service does not exist
     */
    @Operation(summary = "List available appointment times for a service",
            description = "Times are shown in Europe/Warsaw through December 31 of next year, inclusive. "
                    + "Availability is checked again at booking.")
    @ApiResponse(responseCode = "200", description = "Available appointment times at 15-minute intervals")
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (list of violations), cannot be "
            + "read or the date is in the past or beyond December 31 of next year in Europe/Warsaw (ErrorDTO), or "
            + "a required parameter is missing (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {Violation[].class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Value out of range", value = INVALID_OFFER_ID),
                            @ExampleObject(name = "Past date", value = PAST_AVAILABILITY_DATE),
                            @ExampleObject(name = "Beyond the booking horizon", value = BEYOND_BOOKING_HORIZON),
                            @ExampleObject(name = "Missing parameter", value = STANDARD_BAD_REQUEST)
                    }))
    @PublicAccessDocumentation
    @ApiResponse(responseCode = "404", ref = OFFER_NOT_FOUND)
    @SecurityRequirements()
    @GetMapping("/appointments/availability")
    public AppointmentAvailabilityResponse availability(
            @Parameter(description = "ID of the service to book", example = "3")
            @RequestParam @Positive long offerId,
            @Parameter(description = "Day in Europe/Warsaw, from today to December 31 of next year",
                    example = "2027-08-17")
            @RequestParam @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN) LocalDate date) {
        return availabilityService.availability(offerId, date);
    }
}
