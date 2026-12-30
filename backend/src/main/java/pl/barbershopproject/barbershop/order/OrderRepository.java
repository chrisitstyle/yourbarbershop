package pl.barbershopproject.barbershop.order;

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
public interface OrderRepository extends JpaRepository<Order, Long> {

    /** Checks for any registered order, including cancelled and completed appointments. */
    boolean existsByUser_IdUser(Long userId);

    /**
     * Fetches matching orders with the to-one associations needed for DTO mapping.
     * Left joins retain orders missing a customer, catalogue entry or payment without per-order lookups.
     */
    @Query("""
            select o from Order o
            left join fetch o.user
            left join fetch o.offer
            left join fetch o.payment
            where o.orderStatus = :orderStatus
            """)
    List<Order> findOrdersByStatus(@Param("orderStatus") OrderStatus orderStatus);

    /** Fetches the same optional associations as the status filter for the unpaged list. */
    @Override
    @Query("""
            select o from Order o
            left join fetch o.user
            left join fetch o.offer
            left join fetch o.payment
            """)
    List<Order> findAll();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findForUpdateByIdOrder(Long orderId);

}
