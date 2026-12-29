package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse.Customer;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarDetailsResponse.CustomerType;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarSearchRequest;
import pl.barbershopproject.barbershop.appointment.dto.AppointmentCalendarVisitResponse;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@Repository
@RequiredArgsConstructor
class AppointmentCalendarQuery {
    // Both tables enforce these snapshot limits through V15 CHECK constraints.
    private static final int MAX_OCCUPIED_MINUTES = 180 + 30;
    private static final List<String> ACTIVE_STATUSES = List.of("NOWE", "ZREALIZOWANE");
    private static final List<String> ALL_STATUSES = List.of("NOWE", "ZREALIZOWANE", "ANULOWANE");
    private static final String RANGE = """
            WHERE o.visit_date >= :earliest AND o.visit_date < :to
              AND o.order_status IN (:statuses)
              AND TIMESTAMPADD(MINUTE, o.booked_offer_duration_minutes
                    + CASE WHEN o.order_status = 'ANULOWANE' THEN 0 ELSE o.booked_offer_buffer_minutes END,
                    o.visit_date) > :from
            """;
    private static final String VISIT_COLUMNS = """
            CONCAT('%s:', o.%s) AS calendar_id, %s.firstname, %s.lastname,
            o.booked_offer_name, o.visit_date, o.booked_offer_duration_minutes,
            o.booked_offer_buffer_minutes, o.order_status, o.version, p.payment_method, p.payment_status,
            EXISTS(SELECT 1 FROM payment_refund r WHERE r.id_payment = p.id_payment) AS has_refund
            """;

    // All interpolated identifiers come from these fixed schema definitions.
    private record Source(String type, String table, String id, String customer, String customerJoin,
                          String paymentOwner, String phone, CustomerType customerType) {
        String from(boolean contact, boolean payments) {
            return " FROM " + table + " o " + (contact ? customerJoin : "")
                    + (payments ? " LEFT JOIN payment p ON p." + paymentOwner + " = o." + id : "") + "\n";
        }

        String visitColumns() {
            return VISIT_COLUMNS.formatted(type, id, customer, customer);
        }
    }

    private static final Source REGISTERED = new Source("order", "user_order", "id_order", "u",
            "LEFT JOIN `user` u ON u.id_user = o.id_user", "id_order", "NULL", CustomerType.REGISTERED);
    private static final Source GUEST = new Source("guest-order", "guest_order", "id_guest_order", "o",
            "", "id_guest_order", "o.phonenumber", CustomerType.GUEST);

    private final JdbcClient jdbc;
    private final java.time.Clock clock;

    private String restriction(java.sql.ResultSet row, LocalDateTime start) throws java.sql.SQLException {
        return ReschedulingPolicy.restriction(OrderStatus.valueOf(row.getString("order_status")), start,
                LocalDateTime.now(clock.withZone(BUSINESS_ZONE)),
                enumValue(PaymentMethod.class, row.getString("payment_method")),
                enumValue(PaymentStatus.class, row.getString("payment_status")), row.getBoolean("has_refund"));
    }

    List<AppointmentCalendarVisitResponse> findOverlapping(LocalDateTime from, LocalDateTime to) {
        return findOverlapping(from, to, null);
    }

    List<AppointmentCalendarVisitResponse> findOverlapping(
            LocalDateTime from, LocalDateTime to, AppointmentCalendarSearchRequest filters) {
        boolean includeCancelled = filters != null && filters.includeCancelled();
        var parameters = rangeParameters(from, to, includeCancelled);
        var conditions = new ArrayList<String>();
        String text = filters == null || filters.query() == null ? "" : filters.query().strip();
        String digits = text.matches("[0-9+().\\s-]+") ? text.replaceAll("[^0-9]", "") : "";
        if (filters != null) {
            if (filters.appointmentStatus() != null) parameters.put("statuses", List.of(filters.appointmentStatus().name()));
            paymentCondition(conditions, parameters, "payment_method", "method", filters.paymentMethod());
            paymentCondition(conditions, parameters, "payment_status", "status", filters.paymentStatus());
            if (filters.serviceName() != null) {
                conditions.add("CAST(o.booked_offer_name AS BINARY) = CAST(:service AS BINARY)");
                parameters.put("service", filters.serviceName());
            }
        }
        if (!text.isEmpty()) parameters.put("text", text.replace('ł', 'l').replace('Ł', 'L'));
        if (!digits.isEmpty()) parameters.put("digits", digits);
        String sql = visitBranch(REGISTERED, conditions, text, digits)
                + "\nUNION ALL\n" + visitBranch(GUEST, conditions, text, digits)
                + "\nORDER BY visit_date, calendar_id";
        return jdbc.sql(sql).params(parameters).query((row, index) -> {
            LocalDateTime start = row.getObject("visit_date", LocalDateTime.class);
            LocalDateTime end = start.plusMinutes(row.getInt("booked_offer_duration_minutes"));
            OrderStatus status = OrderStatus.valueOf(row.getString("order_status"));
            return new AppointmentCalendarVisitResponse(row.getString("calendar_id"),
                    displayName(row.getString("firstname"), row.getString("lastname")),
                    row.getString("booked_offer_name"), start, end,
                    status == OrderStatus.ANULOWANE ? end : end.plusMinutes(row.getInt("booked_offer_buffer_minutes")),
                    status, row.getLong("version"), restriction(row, start) == null);
        }).list();
    }

    List<String> serviceNames(LocalDateTime from, LocalDateTime to, boolean includeCancelled) {
        return jdbc.sql("SELECT CONVERT(service_name USING utf8mb4) FROM ("
                        + serviceBranch(REGISTERED) + "\nUNION\n" + serviceBranch(GUEST) + ") names")
                .params(rangeParameters(from, to, includeCancelled)).query(String.class).list();
    }

    Optional<AppointmentCalendarDetailsResponse> details(String type, long id) {
        Source source = switch (type) {
            case "order" -> REGISTERED;
            case "guest-order" -> GUEST;
            default -> throw new IllegalArgumentException("Invalid appointment type");
        };
        String sql = "SELECT " + source.visitColumns()
                + ", " + source.customer() + ".email, " + source.phone() + " AS phone,"
                + " o.booked_offer_price"
                + source.from(true, true) + "WHERE o." + source.id() + " = :id";
        return jdbc.sql(sql).param("id", id).query((row, index) -> {
            LocalDateTime start = row.getObject("visit_date", LocalDateTime.class);
            int duration = row.getInt("booked_offer_duration_minutes");
            String reason = restriction(row, start);
            return new AppointmentCalendarDetailsResponse(row.getString("calendar_id"), source.customerType(),
                    new Customer(row.getString("firstname"), row.getString("lastname"),
                            row.getString("phone"), row.getString("email")),
                    BUSINESS_ZONE.getId(), start, start.plusMinutes(duration), duration,
                    row.getInt("booked_offer_buffer_minutes"), row.getString("booked_offer_name"),
                    row.getBigDecimal("booked_offer_price"), "PLN", OrderStatus.valueOf(row.getString("order_status")),
                    enumValue(PaymentMethod.class, row.getString("payment_method")),
                    enumValue(PaymentStatus.class, row.getString("payment_status")), row.getLong("version"), reason == null, reason);
        }).optional();
    }

    private static String serviceBranch(Source source) {
        return "SELECT CAST(o.booked_offer_name AS BINARY) AS service_name" + source.from(false, false) + RANGE;
    }

    private static String visitBranch(Source source, List<String> conditions, String text, String digits) {
        var sql = new StringBuilder("SELECT ").append(source.visitColumns()).append(source.from(true, true)).append(RANGE);
        conditions.forEach(condition -> sql.append(" AND ").append(condition).append('\n'));
        if (!text.isEmpty()) {
            String customer = source.customer();
            sql.append(" AND (").append(contains("CONCAT_WS(' ', " + customer + ".firstname, " + customer + ".lastname)"))
                    .append(" OR ").append(contains("CONCAT_WS(' ', " + customer + ".lastname, " + customer + ".firstname)"))
                    .append(" OR ").append(contains(customer + ".email"));
            if (source == GUEST && !digits.isEmpty()) {
                sql.append(" OR LOCATE(:digits, REGEXP_REPLACE(o.phonenumber, '[^0-9]', '')) > 0");
            }
            sql.append(')');
        }
        return sql.toString();
    }

    private static String contains(String expression) {
        // MySQL's accent-insensitive collation does not match Polish ł to l in LOCATE.
        return "LOCATE(CONVERT(:text USING utf8mb4) COLLATE utf8mb4_0900_ai_ci, "
                + "REPLACE(REPLACE(" + expression + ", 'ł', 'l'), 'Ł', 'L')) > 0";
    }

    private static Map<String, Object> rangeParameters(LocalDateTime from, LocalDateTime to, boolean includeCancelled) {
        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("earliest", from.minusMinutes(MAX_OCCUPIED_MINUTES));
        parameters.put("from", from);
        parameters.put("to", to);
        parameters.put("statuses", includeCancelled ? ALL_STATUSES : ACTIVE_STATUSES);
        return parameters;
    }

    private static void paymentCondition(List<String> conditions, Map<String, Object> parameters,
                                         String column, String parameter, String value) {
        if (value == null) return;
        if ("MISSING".equals(value)) {
            conditions.add("p." + column + " IS NULL");
        } else {
            conditions.add("p." + column + " = :" + parameter);
            parameters.put(parameter, value);
        }
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    private static String displayName(String first, String last) {
        if (first == null || first.isBlank()) return null;
        if (last == null || last.isBlank()) return first.strip();
        String surname = last.strip();
        return first.strip() + " " + surname.substring(0, surname.offsetByCodePoints(0, 1)) + ".";
    }
}
