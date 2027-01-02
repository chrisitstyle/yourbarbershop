package pl.barbershopproject.barbershop.passwordreset;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.auth.event.PasswordResetRequestedEvent;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.validation.PasswordConstraints;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Serializes reset link replacement and consumption by locking the account before its tokens. */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final int TOKEN_LIFETIME_MINUTES = 30;

    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Atomically replaces previous tokens for a known account. The account lock
     * serializes issuers even when no token exists. Read committed avoids locking
     * gaps between unrelated accounts during deletion. Delivery runs after commit.
     *
     * @param email submitted address, ignored if no account matches
     * @param tokenHash SHA-256 hash of the new token
     * @param resetUrl trusted link for delivery only, never persisted
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestPasswordReset(String email, String tokenHash, String resetUrl) {
        Optional<User> account = userRepository.findForUpdateByEmail(email);
        if (account.isEmpty()) {
            return;
        }

        User user = account.orElseThrow();
        passwordResetTokenRepository.deleteByUser(user);

        PasswordResetToken token = new PasswordResetToken();
        token.setUser(user);
        token.setToken(tokenHash);
        token.setExpiryDate(clock.instant().plus(TOKEN_LIFETIME_MINUTES, ChronoUnit.MINUTES));
        passwordResetTokenRepository.save(token);

        eventPublisher.publishEvent(new PasswordResetRequestedEvent(
                user.getEmail(), user.getFirstname(), resetUrl, TOKEN_LIFETIME_MINUTES
        ));
    }

    /**
     * Locks the account before the token, matching account deletion. A concurrent reset
     * may consume the token between the initial lookup and the locking read.
     *
     * @param tokenHash hash of the submitted reset token
     * @param newPassword confirmed password to encode
     * @return the reset outcome, with equality at the expiry instant still valid
     * @throws PasswordTooLongException if the password exceeds the byte limit. The rollback keeps the token valid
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

        PasswordConstraints.validateNewPasswordByteLength(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        passwordResetTokenRepository.delete(token);
        return PasswordResetResult.SUCCESS;
    }
}
