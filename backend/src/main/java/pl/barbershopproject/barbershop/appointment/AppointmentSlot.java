package pl.barbershopproject.barbershop.appointment;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Builder
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Table(name = "appointment_slot", uniqueConstraints = {@UniqueConstraint(
        name = "uq_appointment_slot_visit_date",
        columnNames = "visit_date"
)
}
)
@Entity
public class AppointmentSlot {

    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    private Long idAppointmentSlot;

    /**
     * The unique slot key is the salon's local date and time. Direct JDBC binding
     * keeps the server's daylight saving gaps from shifting a reservation or its lookup.
     */
    @Column(name = "visit_date", nullable = false, unique = true)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime visitDate;

    @Column(name = "id_order")
    private Long idOrder;

    @Column(name = "id_guest_order")
    private Long idGuestOrder;
}
