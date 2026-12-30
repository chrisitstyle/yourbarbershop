package pl.barbershopproject.barbershop.passwordreset;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.time.Clock;
import java.util.Optional;

/** Consumes a reset token atomically with the password update or expired-token cleanup. */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    /** An expired token is removed even though the password change is refused. */
    public enum PasswordResetResult {
        SUCCESS, EXPIRED, INVALID
    }

    /**
     * Locks the account before the token, matching account deletion. A concurrent reset
     * may consume the token between the initial lookup and the locking read.
     *
     * @param tokenHash hash of the submitted reset token
     * @param newPassword confirmed password to encode
     * @return the reset outcome, with equality at the expiry instant still valid
     */
    @Transactional
    public PasswordResetResult resetPassword(String tokenHash, String newPassword) {
        Optional<User> account = passwordResetTokenRepository.findUserIdByTokenHash(tokenHash)
                .flatMap(userRepository::findForUpdateByIdUser);
        if (account.isEmpty()) {
            return PasswordResetResult.INVALID;
        }

        User user = account.orElseThrow();
        Optional<PasswordResetToken> lockedToken =
                passwordResetTokenRepository.findForUpdateByTokenAndUser_IdUser(tokenHash, user.getIdUser());
        if (lockedToken.isEmpty()) {
            return PasswordResetResult.INVALID;
        }

        PasswordResetToken token = lockedToken.orElseThrow();
        if (token.getExpiryDate().isBefore(clock.instant())) {
            passwordResetTokenRepository.delete(token);
            return PasswordResetResult.EXPIRED;
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        passwordResetTokenRepository.delete(token);
        return PasswordResetResult.SUCCESS;
    }
}
