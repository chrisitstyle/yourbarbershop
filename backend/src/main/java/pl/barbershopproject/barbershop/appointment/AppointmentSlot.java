package pl.barbershopproject.barbershop.appointment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Field-based JPA mapping for occupied unit queries.
 * All changes to the units go through {@link AppointmentSlotStore}.
 */
@Entity
@Table(name = "appointment_slot", uniqueConstraints = @UniqueConstraint(
        name = "uq_appointment_slot_visit_date", columnNames = "visit_date"))
class AppointmentSlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idAppointmentSlot;

    /**
     * The unique slot key is the salon's local date and time. Direct JDBC binding
     * keeps the server's daylight saving gaps from shifting a reservation or its lookup.
     */
    @Column(name = "visit_date", nullable = false)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime visitDate;

    @Column(name = "id_order")
    private Long idOrder;

    @Column(name = "id_guest_order")
    private Long idGuestOrder;

    protected AppointmentSlot() {
    }
}
