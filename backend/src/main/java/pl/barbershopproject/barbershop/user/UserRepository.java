package pl.barbershopproject.barbershop.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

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
