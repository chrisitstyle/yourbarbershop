package pl.barbershopproject.barbershop.appointment;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.time.LocalDateTime;
import java.util.List;

/** Reads occupied unit starts. Writes belong to {@link AppointmentSlotStore}. */
interface AppointmentSlotRepository extends Repository<AppointmentSlot, Long> {

    /**
     * Returns occupied unit starts for all owners in [fromInclusive, toExclusive).
     *
     * @param fromInclusive first salon-local timestamp to include
     * @param toExclusive first salon-local timestamp outside the search
     * @return timestamps of occupied units, in no particular order
     */
    @Query("""
            select s.visitDate from AppointmentSlot s
            where s.visitDate >= :fromInclusive and s.visitDate < :toExclusive
            """)
    List<LocalDateTime> occupiedStartsBetween(LocalDateTime fromInclusive, LocalDateTime toExclusive);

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
    List<LocalDateTime> occupiedStartsBetweenExcludingOwner(
            LocalDateTime fromInclusive,
            LocalDateTime toExclusive,
            Long excludedOrderId,
            Long excludedGuestOrderId
    );
}
