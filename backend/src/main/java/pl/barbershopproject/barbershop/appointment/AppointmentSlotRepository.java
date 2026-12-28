package pl.barbershopproject.barbershop.appointment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface AppointmentSlotRepository extends JpaRepository<AppointmentSlot, Long> {

    /** A covering range scan on the unique local-time index, independent of the number of starts. */
    @Query("select s.visitDate from AppointmentSlot s where s.visitDate >= :start and s.visitDate < :end")
    List<LocalDateTime> occupiedBetween(LocalDateTime start, LocalDateTime end);

    /**
     * Returns occupied unit starts in [fromInclusive, toExclusive) except those of the moved appointment.
     * Exactly one owner ID must be supplied. Null-safe comparison of both keys keeps slots belonging
     * to the other order type even when the numeric IDs coincide.
     *
     * @param fromInclusive first salon-local timestamp to include
     * @param toExclusive first salon-local timestamp outside the search
     * @param excludedOrderId registered customer's order ID, or null for a guest
     * @param excludedGuestOrderId guest order ID, or null for a registered customer
     * @return timestamps of units owned by other appointments, in no particular order
     */
    @Query("""
            select s.visitDate from AppointmentSlot s
            where s.visitDate >= :fromInclusive and s.visitDate < :toExclusive
              and (s.idOrder is distinct from :excludedOrderId
                   or s.idGuestOrder is distinct from :excludedGuestOrderId)
            """)
    List<LocalDateTime> occupiedStartsBetweenExcludingOwner(LocalDateTime fromInclusive, LocalDateTime toExclusive,
                                                           Long excludedOrderId, Long excludedGuestOrderId);
}
