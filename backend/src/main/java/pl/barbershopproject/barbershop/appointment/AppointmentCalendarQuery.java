package pl.barbershopproject.barbershop.appointment;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;

import static pl.barbershopproject.barbershop.appointment.AppointmentCalendarResponse.Visit;

@Repository
@RequiredArgsConstructor
class AppointmentCalendarQuery {
    // Both order tables enforce these snapshot limits through V15 CHECK constraints.
    private static final int MAX_OCCUPIED_MINUTES = 180 + 30;

    private static final String SQL = """
            SELECT CONCAT('order:', o.id_order) AS calendar_id, u.firstname, u.lastname,
                   o.booked_offer_name, o.visit_date, o.booked_offer_duration_minutes,
                   o.booked_offer_buffer_minutes, o.order_status
            FROM user_order o
            LEFT JOIN `user` u ON u.id_user = o.id_user
            WHERE o.visit_date >= :earliest AND o.visit_date < :to
              AND o.order_status IN (:statuses)
              AND TIMESTAMPADD(MINUTE, o.booked_offer_duration_minutes + o.booked_offer_buffer_minutes, o.visit_date) > :from
            UNION ALL
            SELECT CONCAT('guest-order:', g.id_guest_order), g.firstname, g.lastname,
                   g.booked_offer_name, g.visit_date, g.booked_offer_duration_minutes,
                   g.booked_offer_buffer_minutes, g.order_status
            FROM guest_order g
            WHERE g.visit_date >= :earliest AND g.visit_date < :to
              AND g.order_status IN (:statuses)
              AND TIMESTAMPADD(MINUTE, g.booked_offer_duration_minutes + g.booked_offer_buffer_minutes, g.visit_date) > :from
            ORDER BY visit_date, calendar_id
            """;

    private final JdbcClient jdbc;

    List<Visit> findOverlapping(LocalDateTime from, LocalDateTime to) {
        return jdbc.sql(SQL)
                .param("earliest", from.minusMinutes(MAX_OCCUPIED_MINUTES))
                .param("from", from)
                .param("to", to)
                .param("statuses", List.of(OrderStatus.NOWE.name(), OrderStatus.ZREALIZOWANE.name()))
                .query((row, index) -> {
                    LocalDateTime start = row.getObject("visit_date", LocalDateTime.class);
                    LocalDateTime end = start.plusMinutes(row.getInt("booked_offer_duration_minutes"));
                    return new Visit(row.getString("calendar_id"),
                            displayName(row.getString("firstname"), row.getString("lastname")),
                            row.getString("booked_offer_name"), start, end,
                            end.plusMinutes(row.getInt("booked_offer_buffer_minutes")),
                            OrderStatus.valueOf(row.getString("order_status")));
                })
                .list();
    }

    private static String displayName(String first, String last) {
        if (first == null || first.isBlank()) {
            return null;
        }
        if (last == null || last.isBlank()) {
            return first.strip();
        }
        String surname = last.strip();
        return first.strip() + " " + surname.substring(0, surname.offsetByCodePoints(0, 1)) + ".";
    }
}
