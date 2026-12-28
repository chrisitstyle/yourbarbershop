package pl.barbershopproject.barbershop.passwordreset;

import org.springframework.data.jpa.repository.JpaRepository;
import pl.barbershopproject.barbershop.user.User;

import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
    /** Even an expired token prevents account deletion while its foreign key exists. */
    boolean existsByUser_IdUser(Long userId);

    Optional<PasswordResetToken> findByToken(String token);
    void deleteByUser(User user);
}
