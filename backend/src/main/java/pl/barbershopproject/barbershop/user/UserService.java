package pl.barbershopproject.barbershop.user;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.passwordreset.PasswordResetTokenRepository;
import pl.barbershopproject.barbershop.security.AuthenticatedUser;
import pl.barbershopproject.barbershop.security.CurrentUserProvider;
import pl.barbershopproject.barbershop.user.dto.CurrentUserResponseDTO;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;
import pl.barbershopproject.barbershop.user.dto.UserDTO;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.user.dto.UserResponseDTO;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;
import pl.barbershopproject.barbershop.user.exception.InvalidRoleException;
import pl.barbershopproject.barbershop.user.exception.SelfDeletionException;
import pl.barbershopproject.barbershop.user.exception.UserDeletionNotAllowedException;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;
import pl.barbershopproject.barbershop.user.mapper.UserCreationDTOMapper;
import pl.barbershopproject.barbershop.user.mapper.UserDTOMapper;
import pl.barbershopproject.barbershop.utils.SecurityUtils;
import pl.barbershopproject.barbershop.validation.PasswordConstraints;

import java.util.List;
import java.util.Objects;

import static pl.barbershopproject.barbershop.utils.SecurityUtils.getActorEmailSafely;

@Service
@RequiredArgsConstructor
public class UserService {

    private static final String EMAIL_ALREADY_EXISTS = "Użytkownik o podanym emailu istnieje!";

    private final CurrentUserProvider currentUserProvider;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditDetailsFactory auditDetails;

    /**
     * Creates an account on behalf of an administrator.
     *
     * @param userCreationDTO validated account details
     * @return the created account
     * @throws EmailAlreadyExistsException if the address is taken before or during insertion
     * @throws InvalidRoleException if the role does not exist
     * @throws PasswordTooLongException if the password exceeds the byte limit
     */
    public UserResponseDTO addUser(UserCreationDTO userCreationDTO) {
        if (userRepository.existsByEmail(userCreationDTO.email())) {
            throw new EmailAlreadyExistsException(EMAIL_ALREADY_EXISTS);
        }

        User user = UserCreationDTOMapper.toEntity(userCreationDTO);
        PasswordConstraints.validateNewPasswordByteLength(user.getPassword());
        user.setPassword(passwordEncoder.encode(user.getPassword()));

        User savedUser = UserEmailConflictTranslator.executeWithEmailConflictTranslation(
                () -> userRepository.save(user), EMAIL_ALREADY_EXISTS
        );

        eventPublisher.publishEvent(new AuditEvent(
                getActorEmailSafely(),
                ActionType.USER_CREATED,
                EntityType.USER,
                String.valueOf(savedUser.getIdUser()),
                auditDetails.userCreated(savedUser.getEmail(), savedUser.getRole())
        ));

        return UserCreationDTOMapper.toResponseDTO(savedUser);
    }

    public CurrentUserResponseDTO getCurrentUser() {
        AuthenticatedUser authenticatedUser = currentUserProvider.getCurrentUser();

        User user = userRepository.findById(authenticatedUser.userId())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        return CurrentUserResponseDTO.from(user);
    }

    public List<UserDTO> getAllUsers() {
        return userRepository.findAllWithOrders()
                .stream()
                .map(UserDTOMapper::toDTO)
                .toList();
    }

    public UserDTO getUserById(Long idUser) {
        AuthenticatedUser authUser = currentUserProvider.getCurrentUser();
        validateUserAccess(authUser, idUser);

        return userRepository.findByIdWithOrders(idUser)
                .map(UserDTOMapper::toDTO)
                .orElseThrow(UserNotFoundException::new);
    }

    /**
     * Updates the profile atomically, allowing the account to retain its own address.
     *
     * @param updatedUser validated profile fields
     * @param idUser account to update
     * @return the updated profile with order history
     * @throws EmailAlreadyExistsException if another account owns the requested address
     * @throws UserNotFoundException if the account does not exist
     * @throws AccessDeniedException if the caller cannot edit the account
     */
    @Transactional
    public UserDTO updateUser(UserProfileUpdateRequestDTO updatedUser, Long idUser) {
        AuthenticatedUser authUser = currentUserProvider.getCurrentUser();
        validateUserAccess(authUser, idUser);

        User existingUser = userRepository.findByIdWithOrders(idUser)
                .orElseThrow(UserNotFoundException::new);

        boolean emailChanged = !Objects.equals(existingUser.getEmail(), updatedUser.email());
        updateUserFields(existingUser, updatedUser);

        // Check a changed email before publishing the audit event instead of waiting for commit.
        User savedUser = emailChanged
                ? UserEmailConflictTranslator.executeWithEmailConflictTranslation(() -> userRepository.saveAndFlush(existingUser), EMAIL_ALREADY_EXISTS)
                : userRepository.save(existingUser);

        eventPublisher.publishEvent(new AuditEvent(
                SecurityUtils.getActorEmailSafely(),
                ActionType.USER_UPDATED,
                EntityType.USER,
                String.valueOf(idUser),
                auditDetails.userUpdated(savedUser.getEmail(), savedUser.getFirstname(), savedUser.getLastname())
        ));

        return UserDTOMapper.toDTO(savedUser);
    }

    /**
     * Deletes another account only if it has no orders or password reset tokens.
     * The deletion and its audit event share the same transaction.
     *
     * @param idUser account selected by the administrator
     * @throws SelfDeletionException if the administrator selected their own account
     * @throws UserNotFoundException if the account does not exist
     * @throws UserDeletionNotAllowedException if dependent records prevent deletion
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteUserById(Long idUser) {
        AuthenticatedUser authUser = currentUserProvider.getCurrentUser();

        if (Objects.equals(authUser.userId(), idUser)) {
            throw new SelfDeletionException("Nie można usunąć własnego konta");
        }

        // InnoDB foreign-key checks need a shared lock on this parent row. Once we hold
        // its write lock, READ_COMMITTED sees earlier inserts and new ones must wait.
        User target = userRepository.findForUpdateByIdUser(idUser)
                .orElseThrow(UserNotFoundException::new);
        if (orderRepository.existsByUser_IdUser(idUser)) {
            throw new UserDeletionNotAllowedException("Nie można usunąć użytkownika z historią zamówień");
        }
        if (passwordResetTokenRepository.existsByUser_IdUser(idUser)) {
            throw new UserDeletionNotAllowedException("Nie można usunąć użytkownika z tokenem resetowania hasła");
        }

        userRepository.delete(target);

        eventPublisher.publishEvent(new AuditEvent(
                SecurityUtils.getActorEmailSafely(),
                ActionType.USER_DELETED,
                EntityType.USER,
                String.valueOf(idUser),
                null
        ));
    }

    private void validateUserAccess(AuthenticatedUser authenticatedUser, Long targetUserId) {
        if (!authenticatedUser.userId().equals(targetUserId)
                && authenticatedUser.role() != Role.ADMIN) {
            throw new AccessDeniedException("You are not allowed to access this user");
        }
    }

    private void updateUserFields(User existing, UserProfileUpdateRequestDTO updated) {
        existing.setFirstname(updated.firstname());
        existing.setLastname(updated.lastname());
        existing.setEmail(updated.email());
    }

}
