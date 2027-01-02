package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarReadRepository.DetailsRow;
import pl.barbershopproject.barbershop.appointment.AppointmentCalendarReadRepository.VisitRow;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarCustomerResponseDTO;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse.CustomerType;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarOpeningHoursResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchRequest;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarVisitResponse;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentNotFoundException;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

/**
 * Reads the calendar in a read-only transaction or joins the caller's transaction.
 * Builds administrator calendar views and move contexts from historical bookings.
 * Each operation evaluates rescheduling at one salon-local time, independently of the booking horizon.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AppointmentCalendarService {
    private static final String BOOKED_PRICE_CURRENCY = "PLN";

    private final AppointmentCalendarReadRepository calendarRepository;
    private final SalonOpeningHoursService openingHoursService;
    private final Clock clock;

    /**
     * Reads existing appointments independently of the booking horizon.
     * @param fromInclusive first included day
     * @param toExclusive first excluded day
     * @return the calendar and salon schedule
     * @throws InvalidAppointmentRequestException for an unsupported database range or more than 42 days
     */
    public AppointmentCalendarResponse getCalendar(LocalDate fromInclusive, LocalDate toExclusive) {
        new AppointmentDateRange(fromInclusive, toExclusive).validateOverlapQuery();
        return new AppointmentCalendarResponse(BUSINESS_ZONE.getId(), buildWeeklySchedule(fromInclusive),
                toVisitResponses(calendarRepository.findOverlapping(
                        fromInclusive.atStartOfDay(), toExclusive.atStartOfDay())));
    }

    /**
     * Searches visits while keeping the service selector independent of the other filters.
     * @param request filters and the same half-open range as {@link #getCalendar}, including legacy visits
     * @return matching visits and the service names for the range
     * @throws InvalidAppointmentRequestException for invalid filters or an unsupported calendar range
     */
    public AppointmentCalendarSearchResponse searchAppointments(AppointmentCalendarSearchRequest request) {
        new AppointmentDateRange(request.from(), request.to()).validateOverlapQuery();
        validateFilters(request);
        var criteria = new AppointmentCalendarSearchCriteria(
                request.query(), request.includeCancelled(), request.appointmentStatus(),
                request.paymentStatus(), request.paymentMethod(), request.serviceName());
        LocalDateTime fromInclusive = request.from().atStartOfDay();
        LocalDateTime toExclusive = request.to().atStartOfDay();
        return new AppointmentCalendarSearchResponse(BUSINESS_ZONE.getId(), buildWeeklySchedule(request.from()),
                toVisitResponses(calendarRepository.findOverlapping(fromInclusive, toExclusive, criteria)),
                calendarRepository.findServiceNames(fromInclusive, toExclusive, criteria.includeCancelled()));
    }

    /**
     * Loads a registered or guest order independently of the booking horizon.
     * @param orderType calendar source (order or guest-order)
     * @param orderId positive order key in that source
     * @return the visit and its rescheduling eligibility
     * @throws InvalidAppointmentRequestException for an invalid source or key
     * @throws AppointmentNotFoundException if the appointment does not exist
     */
    public AppointmentCalendarDetailsResponse getAppointmentDetails(String orderType, long orderId) {
        return toDetailsResponse(getRequiredDetails(orderType, orderId), currentSalonTime());
    }

    /**
     * Uses the eligibility decision and booked service from a single calendar lookup.
     * @param orderType calendar source (order or guest-order)
     * @param orderId positive order key in that source
     * @return the verified owner and timing needed to preview a move
     * @throws InvalidAppointmentRequestException for an invalid source or key
     * @throws AppointmentNotFoundException if the appointment does not exist
     * @throws ReschedulingPolicy.Conflict if the visit cannot be moved
     */
    public AppointmentReschedulingContext getReschedulingContext(String orderType, long orderId) {
        DetailsRow details = getRequiredDetails(orderType, orderId);
        VisitRow visit = details.visit();
        LocalDateTime referenceTime = currentSalonTime();
        String restriction = reschedulingRestriction(visit, referenceTime);
        if (restriction != null) {
            throw new ReschedulingPolicy.Conflict(restriction);
        }
        return new AppointmentReschedulingContext(details.owner(), visit.start(), visit.durationMinutes(),
                visit.bufferMinutes(), visit.version(), referenceTime);
    }

    private static void validateFilters(AppointmentCalendarSearchRequest request) {
        validatePaymentFilter(PaymentStatus.class, request.paymentStatus());
        validatePaymentFilter(PaymentMethod.class, request.paymentMethod());
        if (request.appointmentStatus() == OrderStatus.ANULOWANE && !request.includeCancelled()) {
            throw new InvalidAppointmentRequestException("Invalid calendar filters");
        }
    }

    private static <T extends Enum<T>> void validatePaymentFilter(Class<T> type, String filter) {
        if (filter == null || AppointmentCalendarSearchCriteria.MISSING_PAYMENT_VALUE.equals(filter)) {
            return;
        }
        try {
            Enum.valueOf(type, filter);
        } catch (IllegalArgumentException ignored) {
            throw new InvalidAppointmentRequestException("Invalid calendar filters");
        }
    }

    private DetailsRow getRequiredDetails(String orderType, long orderId) {
        if (orderId <= 0) {
            throw new InvalidAppointmentRequestException("Invalid appointment identifier");
        }
        return calendarRepository.findDetails(orderType, orderId)
                .orElseThrow(AppointmentNotFoundException::new);
    }

    private LocalDateTime currentSalonTime() {
        return LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
    }

    private static String reschedulingRestriction(VisitRow visit, LocalDateTime referenceTime) {
        return ReschedulingPolicy.restriction(visit.status(), visit.start(), referenceTime,
                visit.paymentMethod(), visit.paymentStatus(), visit.hasRefund());
    }

    private static AppointmentCalendarDetailsResponse toDetailsResponse(
            DetailsRow details, LocalDateTime referenceTime) {
        VisitRow visit = details.visit();
        String restriction = reschedulingRestriction(visit, referenceTime);
        CustomerType customerType = details.owner().orderId() != null ? CustomerType.REGISTERED : CustomerType.GUEST;
        AppointmentCalendarCustomerResponseDTO customer = new AppointmentCalendarCustomerResponseDTO(
                visit.firstName(), visit.lastName(), details.phone(), details.email());
        return new AppointmentCalendarDetailsResponse(visit.calendarId(), customerType, customer, BUSINESS_ZONE.getId(),
                visit.start(), calculateServiceEnd(visit), visit.durationMinutes(), visit.bufferMinutes(),
                visit.serviceName(), details.bookedPrice(), BOOKED_PRICE_CURRENCY, visit.status(),
                visit.paymentMethod(), visit.paymentStatus(), visit.version(), restriction == null, restriction);
    }

    private List<AppointmentCalendarVisitResponse> toVisitResponses(List<VisitRow> visits) {
        LocalDateTime referenceTime = currentSalonTime();
        return visits.stream().map(visit -> toVisitResponse(visit, referenceTime)).toList();
    }

    private static AppointmentCalendarVisitResponse toVisitResponse(
            VisitRow visit, LocalDateTime referenceTime) {
        LocalDateTime end = calculateServiceEnd(visit);
        // Match the overlap query without changing the historical buffer shown in details.
        LocalDateTime blockedUntil = visit.status() == OrderStatus.ANULOWANE
                ? end : end.plusMinutes(visit.bufferMinutes());
        String customerName = formatCustomerDisplayName(visit.firstName(), visit.lastName());
        return new AppointmentCalendarVisitResponse(visit.calendarId(), customerName, visit.serviceName(),
                visit.start(), end, blockedUntil, visit.status(), visit.version(),
                reschedulingRestriction(visit, referenceTime) == null);
    }

    private static LocalDateTime calculateServiceEnd(VisitRow visit) {
        return visit.start().plusMinutes(visit.durationMinutes());
    }

    private static String formatCustomerDisplayName(String firstName, String lastName) {
        if (firstName == null || firstName.isBlank()) {
            return null;
        }
        if (lastName == null || lastName.isBlank()) {
            return firstName.strip();
        }
        String surname = lastName.strip();
        return firstName.strip() + " " + surname.substring(0, surname.offsetByCodePoints(0, 1)) + ".";
    }

    private Map<DayOfWeek, AppointmentCalendarOpeningHoursResponse> buildWeeklySchedule(LocalDate fromInclusive) {
        var weeklySchedule = new EnumMap<DayOfWeek, AppointmentCalendarOpeningHoursResponse>(DayOfWeek.class);
        // The first seven dates cover the recurring schedule, even for a shorter request.
        for (int offset = 0; offset < DayOfWeek.values().length; offset++) {
            LocalDate date = fromInclusive.plusDays(offset);
            var hours = openingHoursService.hoursFor(date);
            weeklySchedule.put(date.getDayOfWeek(), new AppointmentCalendarOpeningHoursResponse(
                    hours.closed() ? Boolean.TRUE : null, hours.open(), hours.close()));
        }
        return weeklySchedule;
    }
}
