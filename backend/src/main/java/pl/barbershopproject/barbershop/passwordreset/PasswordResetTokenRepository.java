package pl.barbershopproject.barbershop.passwordreset;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import pl.barbershopproject.barbershop.user.User;

import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
    /** Even an expired token prevents account deletion while its foreign key exists. */
    boolean existsByUser_IdUser(Long userId);

    Optional<PasswordResetToken> findByToken(String token);

    /** Looks up only the account ID so the account can be locked before the token. */
    @Query("select t.user.idUser from PasswordResetToken t where t.token = :tokenHash")
    Optional<Long> findUserIdByTokenHash(String tokenHash);

    /** Rechecks ownership and locks the current token row after acquiring the account lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PasswordResetToken> findForUpdateByTokenAndUser_IdUser(String tokenHash, Long userId);

    /**
     * Deletes current rows after locking the account. A derived delete would first
     * select entities from a potentially older repeatable-read snapshot.
     *
     * @param user locked owner of the tokens to invalidate
     */
    @Modifying
    @Query("delete from PasswordResetToken t where t.user = :user")
    void deleteByUser(User user);
}
