package pl.barbershopproject.barbershop.exception;


import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.config.SalonLocalDateTimeSchema.SALON_LOCAL_DATE_TIME_PATTERN;

/**
 * DTO representing a standardized error response.
 * <p>
 * This record is used by the GlobalExceptionHandler to return consistent
 * JSON error structures to the client whenever an exception occurs in the API.
 *
 * @param message   the user-friendly error message describing what went wrong
 * @param status    the string representation of the HTTP status (e.g., "NOT_FOUND")
 * @param code      optional machine-readable business conflict code
 * @param timestamp the exact date and time when the error occurred
 */
@Schema(description = "Standardized API error response payload returned by GlobalExceptionHandler")
public record ErrorDTO(
        @Schema(description = "User-friendly error message describing what went wrong, or null if the cause has no message",
                types = {"string", "null"}, example = "Selected appointment slot is already taken")
        String message,

        @Schema(description = "String representation of the HTTP status code", example = "BAD_REQUEST")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        String status,

        @Schema(implementation = String.class,
                description = "Time of the error in Europe/Warsaw, without an offset",
                example = "2027-07-24T20:15:00", pattern = SALON_LOCAL_DATE_TIME_PATTERN)
        LocalDateTime timestamp,
        @Schema(description = """
                Machine-readable error code, omitted for errors without one. New codes can be added. Known codes:
                - `APPOINTMENT_SLOT_TAKEN`: the appointment slot is taken
                - `APPOINTMENT_STALE`: the appointment has changed since it was read
                - `APPOINTMENT_NOT_FUTURE_OR_PLANNED`: only planned future appointments can be moved
                - `PAYMENT_NOT_ELIGIBLE`: the payment state does not allow moving the appointment
                - `ONLINE_PAYMENT_UNAVAILABLE`: the appointment starts too soon for online payment""",
                example = "APPOINTMENT_SLOT_TAKEN")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String code
) {
    public ErrorDTO(String message, String status, LocalDateTime timestamp) {
        this(message, status, timestamp, null);
    }
}
