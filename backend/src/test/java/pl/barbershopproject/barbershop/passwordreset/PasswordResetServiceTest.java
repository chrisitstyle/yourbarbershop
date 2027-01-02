package pl.barbershopproject.barbershop.passwordreset;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static pl.barbershopproject.barbershop.passwordreset.PasswordResetResult.INVALID;
import static pl.barbershopproject.barbershop.utils.testentities.PasswordResetTokenTestEntities.createPasswordResetToken;
import static pl.barbershopproject.barbershop.utils.testentities.UserTestEntities.createUser;

/** Covers races between locating the owner and acquiring the reset locks, and the byte limit of new passwords. */
class PasswordResetServiceTest {

    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-16T12:00:00Z"), ZoneOffset.UTC);
    private final PasswordResetService service = new PasswordResetService(
            tokens, users, encoder, clock, mock(ApplicationEventPublisher.class)
    );

    @Test
    void refusesResetWhenTheAccountDisappearsBeforeLocking() {
        when(tokens.findUserIdByTokenHash("hash")).thenReturn(Optional.of(1L));
        when(users.findForUpdateByIdUser(1L)).thenReturn(Optional.empty());

        assertEquals(INVALID, service.resetPassword("hash", "unused"));

        verify(tokens).findUserIdByTokenHash("hash");
        verify(users).findForUpdateByIdUser(1L);
        verifyNoMoreInteractions(tokens, users, encoder);
    }

    @Test
    void rechecksOwnershipAfterLockingTheAccountAndRejectsAnAlreadyConsumedToken() {
        User user = createUser();
        Long userId = user.getIdUser();
        when(tokens.findUserIdByTokenHash("hash")).thenReturn(Optional.of(userId));
        when(users.findForUpdateByIdUser(userId)).thenReturn(Optional.of(user));
        when(tokens.findForUpdateByTokenAndUser_IdUser("hash", userId)).thenReturn(Optional.empty());

        assertEquals(INVALID, service.resetPassword("hash", "unused"));

        InOrder locks = inOrder(users, tokens);
        locks.verify(tokens).findUserIdByTokenHash("hash");
        locks.verify(users).findForUpdateByIdUser(userId);
        locks.verify(tokens).findForUpdateByTokenAndUser_IdUser("hash", userId);
        verifyNoMoreInteractions(tokens, users, encoder);
    }

    @Test
    void rejectsATooLongPasswordWithoutChangingTheAccountOrTheToken() {
        User user = createUser();
        String currentHash = user.getPassword();
        Long userId = user.getIdUser();
        when(tokens.findUserIdByTokenHash("hash")).thenReturn(Optional.of(userId));
        when(users.findForUpdateByIdUser(userId)).thenReturn(Optional.of(user));
        when(tokens.findForUpdateByTokenAndUser_IdUser("hash", userId))
                .thenReturn(Optional.of(createPasswordResetToken(user, "hash", clock.instant())));

        assertThrows(PasswordTooLongException.class, () -> service.resetPassword("hash", "a".repeat(73)));

        assertEquals(currentHash, user.getPassword());
        verify(tokens).findUserIdByTokenHash("hash");
        verify(users).findForUpdateByIdUser(userId);
        verify(tokens).findForUpdateByTokenAndUser_IdUser("hash", userId);
        verifyNoMoreInteractions(tokens, users, encoder);
    }
}
