package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pl.barbershopproject.barbershop.appointment.exception.InvalidAppointmentRequestException;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads both order tables in salon-local time. Callers validate ranges and filters before querying.
 * The list projection omits contact details and price even when a search uses contact columns.
 */
@Repository
@RequiredArgsConstructor
class AppointmentCalendarReadRepository {

    // V15 caps duration and buffer in both tables. This bounds the index scan without losing
    // visits that started before the range and overlap it only through their buffer.
    private static final int MAX_OCCUPIED_MINUTES = 180 + 30;
    private static final List<String> NON_CANCELLED_STATUSES = List.of(
            OrderStatus.NOWE.name(), OrderStatus.ZREALIZOWANE.name());
    private static final List<String> ALL_STATUSES = List.of(
            OrderStatus.NOWE.name(), OrderStatus.ZREALIZOWANE.name(), OrderStatus.ANULOWANE.name());

    // Cancelled visits retain the booked buffer in details but overlap only for the service itself.
    private static final String OVERLAPPING_VISITS_CONDITION = """
            WHERE o.visit_date >= :earliest AND o.visit_date < :toExclusive
              AND o.order_status IN (:statuses)
              AND TIMESTAMPADD(MINUTE, o.booked_offer_duration_minutes
                    + CASE WHEN o.order_status = 'ANULOWANE' THEN 0 ELSE o.booked_offer_buffer_minutes END,
                    o.visit_date) > :fromInclusive
            """;
    private static final String VISIT_SELECT_COLUMNS = """
            CONCAT('%s:', o.%s) AS calendar_id, %s.firstname, %s.lastname,
            o.booked_offer_name, o.visit_date, o.booked_offer_duration_minutes,
            o.booked_offer_buffer_minutes, o.order_status, o.version, p.payment_method, p.payment_status,
            EXISTS(SELECT 1 FROM payment_refund r WHERE r.id_payment = p.id_payment) AS has_refund
            """;

    /** Fixed table, alias and join fragments used to interpolate SQL identifiers independently of user input. */
    private record Source(String orderType, String table, String orderIdColumn, String customer,
                          String customerJoin, String phone) {

        String fromClause() {
            return " FROM " + table + " o " + customerJoin
                    + " LEFT JOIN payment p ON p." + orderIdColumn + " = o." + orderIdColumn + "\n";
        }

        String visitColumns() {
            return VISIT_SELECT_COLUMNS.formatted(orderType, orderIdColumn, customer, customer);
        }
    }

    private static final Source REGISTERED_ORDER_SOURCE = new Source("order", "user_order", "id_order", "u",
            "LEFT JOIN `user` u ON u.id_user = o.id_user", "NULL");
    private static final Source GUEST_ORDER_SOURCE = new Source("guest-order", "guest_order", "id_guest_order", "o",
            "", "o.phonenumber");

    /**
     * Shared columns for a single visit. The calendar ID includes the order source.
     * @param calendarId source-prefixed key used for stable ordering across the two tables
     * @param firstName given name, possibly absent after a left join
     * @param lastName surname, possibly absent after a left join
     * @param serviceName name recorded when booking
     * @param start salon-local visit start
     * @param durationMinutes booked service duration without the buffer
     * @param bufferMinutes original buffer, including for cancelled orders
     * @param status order status
     * @param version order version at read time
     * @param paymentMethod payment method, null for a missing payment
     * @param paymentStatus payment status, null for a missing payment
     * @param hasRefund whether a refund record exists for this payment
     */
    record VisitRow(String calendarId, String firstName, String lastName, String serviceName,
                    LocalDateTime start, int durationMinutes, int bufferMinutes, OrderStatus status,
                    long version, PaymentMethod paymentMethod, PaymentStatus paymentStatus, boolean hasRefund) {}

    /**
     * Additional fields selected only when reading a single order.
     * @param visit columns shared with the calendar list
     * @param owner order key in the selected table, independent of the customer account
     * @param phone guest phone number, null for registered orders
     * @param email contact address if available
     * @param bookedPrice original price independent of the current offer
     */
    record DetailsRow(VisitRow visit, AppointmentSlotOwner owner, String phone, String email, BigDecimal bookedPrice) {}

    private final JdbcClient jdbcClient;

    /**
     * @param fromInclusive inclusive lower bound
     * @param toExclusive exclusive upper bound
     * @return non-cancelled visits overlapping the range, ordered by start and calendar ID
     */
    List<VisitRow> findOverlapping(LocalDateTime fromInclusive, LocalDateTime toExclusive) {
        return findOverlapping(fromInclusive, toExclusive, AppointmentCalendarSearchCriteria.DEFAULT);
    }

    /**
     * @param fromInclusive inclusive lower bound
     * @param toExclusive exclusive upper bound
     * @param criteria validated filters independent of the requested date range
     * @return matching visits from both sources, ordered by start and calendar ID
     */
    List<VisitRow> findOverlapping(
            LocalDateTime fromInclusive, LocalDateTime toExclusive, AppointmentCalendarSearchCriteria criteria) {
        Map<String, Object> parameters = rangeParameters(fromInclusive, toExclusive, criteria.includeCancelled());
        var filterConditions = new ArrayList<String>();
        String searchText = criteria.searchText() == null ? "" : criteria.searchText().strip();
        String phoneDigits = searchText.matches("[0-9+().\\s-]+") ? searchText.replaceAll("[^0-9]", "") : "";
        if (criteria.appointmentStatus() != null) {
            parameters.put("statuses", List.of(criteria.appointmentStatus().name()));
        }
        addPaymentCondition(filterConditions, parameters, "payment_method", "method", criteria.paymentMethod());
        addPaymentCondition(filterConditions, parameters, "payment_status", "status", criteria.paymentStatus());
        if (criteria.serviceName() != null) {
            filterConditions.add("CAST(o.booked_offer_name AS BINARY) = CAST(:service AS BINARY)");
            parameters.put("service", criteria.serviceName());
        }
        if (!searchText.isEmpty()) {
            parameters.put("searchText", searchText.replace('ł', 'l').replace('Ł', 'L'));
        }
        if (!phoneDigits.isEmpty()) {
            parameters.put("phoneDigits", phoneDigits);
        }
        String sql = visitBranch(REGISTERED_ORDER_SOURCE, filterConditions, searchText, phoneDigits)
                + "\nUNION ALL\n" + visitBranch(GUEST_ORDER_SOURCE, filterConditions, searchText, phoneDigits)
                + "\nORDER BY visit_date, calendar_id";
        return jdbcClient.sql(sql).params(parameters).query((row, index) -> mapVisit(row)).list();
    }

    /**
     * Reads names independently of text, payment and service filters. Binary UNION preserves
     * case and accent differences that the default collation would otherwise collapse.
     * @param fromInclusive inclusive lower bound
     * @param toExclusive exclusive upper bound
     * @param includeCancelled whether cancelled visits contribute names
     * @return distinct historical service names in unspecified order
     */
    List<String> findServiceNames(LocalDateTime fromInclusive, LocalDateTime toExclusive, boolean includeCancelled) {
        String sql = "SELECT CONVERT(service_name USING utf8mb4) FROM ("
                + serviceBranch(REGISTERED_ORDER_SOURCE) + "\nUNION\n"
                + serviceBranch(GUEST_ORDER_SOURCE) + ") names";
        return jdbcClient.sql(sql).params(rangeParameters(fromInclusive, toExclusive, includeCancelled))
                .query(String.class).list();
    }

    /**
     * @param orderType order source (order or guest-order)
     * @param orderId primary key within that source
     * @return the matching order even if its user or payment is missing, or empty for an unknown key
     * @throws InvalidAppointmentRequestException for an unsupported source
     */
    Optional<DetailsRow> findDetails(String orderType, long orderId) {
        Source source = switch (orderType) {
            case "order" -> REGISTERED_ORDER_SOURCE;
            case "guest-order" -> GUEST_ORDER_SOURCE;
            default -> throw new InvalidAppointmentRequestException("Invalid appointment type");
        };
        String sql = "SELECT " + source.visitColumns()
                + ", o." + source.orderIdColumn() + " AS order_key, " + source.customer() + ".email, "
                + source.phone() + " AS phone, o.booked_offer_price"
                + source.fromClause() + "WHERE o." + source.orderIdColumn() + " = :orderId";
        return jdbcClient.sql(sql).param("orderId", orderId).query((row, index) -> {
            long persistedOrderId = row.getLong("order_key");
            AppointmentSlotOwner owner = source == REGISTERED_ORDER_SOURCE
                    ? new AppointmentSlotOwner(persistedOrderId, null)
                    : new AppointmentSlotOwner(null, persistedOrderId);
            return new DetailsRow(mapVisit(row), owner, row.getString("phone"), row.getString("email"),
                    row.getBigDecimal("booked_offer_price"));
        }).optional();
    }

    private static VisitRow mapVisit(ResultSet row) throws SQLException {
        return new VisitRow(row.getString("calendar_id"), row.getString("firstname"), row.getString("lastname"),
                row.getString("booked_offer_name"), row.getObject("visit_date", LocalDateTime.class),
                row.getInt("booked_offer_duration_minutes"), row.getInt("booked_offer_buffer_minutes"),
                OrderStatus.valueOf(row.getString("order_status")), row.getLong("version"),
                enumValue(PaymentMethod.class, row.getString("payment_method")),
                enumValue(PaymentStatus.class, row.getString("payment_status")), row.getBoolean("has_refund"));
    }

    private static String serviceBranch(Source source) {
        return "SELECT CAST(o.booked_offer_name AS BINARY) AS service_name FROM "
                + source.table() + " o\n" + OVERLAPPING_VISITS_CONDITION;
    }

    private static String visitBranch(
            Source source, List<String> filterConditions, String searchText, String phoneDigits) {
        var sql = new StringBuilder("SELECT ").append(source.visitColumns())
                .append(source.fromClause()).append(OVERLAPPING_VISITS_CONDITION);
        filterConditions.forEach(condition -> sql.append(" AND ").append(condition).append('\n'));
        if (!searchText.isEmpty()) {
            String customer = source.customer();
            String fullName = "CONCAT_WS(' ', %s.firstname, %s.lastname)".formatted(customer, customer);
            String reversedName = "CONCAT_WS(' ', %s.lastname, %s.firstname)".formatted(customer, customer);
            sql.append(" AND (").append(containsText(fullName))
                    .append(" OR ").append(containsText(reversedName))
                    .append(" OR ").append(containsText(customer + ".email"));
            if (source == GUEST_ORDER_SOURCE && !phoneDigits.isEmpty()) {
                sql.append(" OR LOCATE(:phoneDigits, REGEXP_REPLACE(o.phonenumber, '[^0-9]', '')) > 0");
            }
            sql.append(')');
        }
        return sql.toString();
    }

    private static String containsText(String expression) {
        // MySQL's accent-insensitive collation does not match Polish ł to l in LOCATE.
        return "LOCATE(CONVERT(:searchText USING utf8mb4) COLLATE utf8mb4_0900_ai_ci, "
                + "REPLACE(REPLACE(" + expression + ", 'ł', 'l'), 'Ł', 'L')) > 0";
    }

    private static Map<String, Object> rangeParameters(
            LocalDateTime fromInclusive, LocalDateTime toExclusive, boolean includeCancelled) {
        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("earliest", fromInclusive.minusMinutes(MAX_OCCUPIED_MINUTES));
        parameters.put("fromInclusive", fromInclusive);
        parameters.put("toExclusive", toExclusive);
        parameters.put("statuses", includeCancelled ? ALL_STATUSES : NON_CANCELLED_STATUSES);
        return parameters;
    }

    private static void addPaymentCondition(List<String> filterConditions, Map<String, Object> parameters,
                                            String column, String parameter, String value) {
        if (value == null) {
            return;
        }
        if (AppointmentCalendarSearchCriteria.MISSING_PAYMENT_VALUE.equals(value)) {
            filterConditions.add("p." + column + " IS NULL");
        } else {
            filterConditions.add("p." + column + " = :" + parameter);
            parameters.put(parameter, value);
        }
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }
}
