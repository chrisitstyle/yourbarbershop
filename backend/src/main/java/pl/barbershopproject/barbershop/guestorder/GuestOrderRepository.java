package pl.barbershopproject.barbershop.guestorder;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;
import java.util.Optional;

@Repository
public interface GuestOrderRepository extends JpaRepository<GuestOrder, Long> {

    /**
     * Fetches matching guest orders with their offer and optional payment.
     * Joining the inverse association avoids a payment lookup per guest order.
     */
    @Query("""
            select g from GuestOrder g
            left join fetch g.offer
            left join fetch g.payment
            where g.orderStatus = :orderStatus
            """)
    List<GuestOrder> findGuestOrdersByStatus(@Param("orderStatus") OrderStatus orderStatus);

    /** Loads the unpaged list with the same optional payment data as the status filter. */
    @Override
    @Query("""
            select g from GuestOrder g
            left join fetch g.offer
            left join fetch g.payment
            """)
    List<GuestOrder> findAll();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GuestOrder> findForUpdateByIdGuestOrder(Long guestOrderId);
}
