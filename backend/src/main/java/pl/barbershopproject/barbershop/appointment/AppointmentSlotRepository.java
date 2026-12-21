package pl.barbershopproject.barbershop.appointment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface AppointmentSlotRepository extends JpaRepository<AppointmentSlot, Long> {

    /** A covering range scan on the unique local-time index, independent of the number of starts. */
    @Query("select s.visitDate from AppointmentSlot s where s.visitDate >= :start and s.visitDate < :end")
    List<LocalDateTime> occupiedBetween(LocalDateTime start, LocalDateTime end);
}
