package pl.barbershopproject.barbershop.user;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    /** Locks the account until transaction completion without fetching its order history. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForUpdateByIdUser(Long userId);

    @Query("select u.idUser from User u where u.idUser in :ids and u.role = :role")
    List<Long> findIdsWithRole(java.util.Set<Long> ids, Role role);

    boolean existsByEmail(String email);
    Optional<User> findByEmail(String email);
    Optional<User> findByEmailIgnoreCase(String email);

    @Query("SELECT DISTINCT u FROM User u " +
            "LEFT JOIN FETCH u.userOrders o " +
            "LEFT JOIN FETCH o.offer " +
            "LEFT JOIN FETCH o.payment")
    List<User> findAllWithOrders();

    @Query("SELECT DISTINCT u FROM User u " +
            "LEFT JOIN FETCH u.userOrders o " +
            "LEFT JOIN FETCH o.offer " +
            "LEFT JOIN FETCH o.payment " +
            "WHERE u.idUser = ?1")
    Optional<User> findByIdWithOrders(Long id);
}
