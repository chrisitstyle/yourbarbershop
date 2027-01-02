package pl.barbershopproject.barbershop.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import pl.barbershopproject.barbershop.audit.AuditDetailsFactory;
import pl.barbershopproject.barbershop.audit.enums.ActionType;
import pl.barbershopproject.barbershop.audit.enums.EntityType;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;
import pl.barbershopproject.barbershop.offer.dto.BookedOfferDTO;
import pl.barbershopproject.barbershop.order.Order;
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
import pl.barbershopproject.barbershop.user.exception.SelfDeletionException;
import pl.barbershopproject.barbershop.user.exception.UserDeletionNotAllowedException;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;
import pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.UserTestEntities;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private UserRepository userRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private PasswordResetTokenRepository passwordResetTokenRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final ObjectMapper json = new ObjectMapper();
    private UserService userService;

    private User user;
    private UserResponseDTO userResponseDTO;
    private UserCreationDTO userCreationDTO;

    @BeforeEach
    void setUp() {
        userService = new UserService(currentUserProvider, userRepository, orderRepository,
                passwordResetTokenRepository, passwordEncoder, eventPublisher, new AuditDetailsFactory(json));
        userCreationDTO = UserTestEntities.createUserCreationDTO();

        user = UserTestEntities.createUser();
        user.setIdUser(1L);
        user.setPassword("encoded_password");

        userResponseDTO = UserTestEntities.createUserResponseDTO();
    }

    @Test
    void addUser_ReturnsUserResponseDTO_WhenSuccessful() {
        when(userRepository.existsByEmail(userCreationDTO.email())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded_password");
        when(userRepository.save(any(User.class))).thenReturn(user);

        UserResponseDTO result = userService.addUser(userCreationDTO);

        assertNotNull(result);
        assertEquals(userResponseDTO.email(), result.email());

        verify(userRepository).existsByEmail(userCreationDTO.email());
        verify(eventPublisher, times(1)).publishEvent(any(AuditEvent.class));
    }

    @Test
    void addUser_ThrowsException_WhenUserEmailExists() {
        when(userRepository.existsByEmail(userCreationDTO.email())).thenReturn(true);

        assertThrows(
                EmailAlreadyExistsException.class,
                () -> userService.addUser(userCreationDTO)
        );

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void addUser_ThrowsPasswordTooLongException_WhenPasswordExceedsTheByteLimit() {
        UserCreationDTO tooLongPassword = new UserCreationDTO("Anna", "Nowak", "new@example.com", "a".repeat(73),
                "USER");

        assertThrows(PasswordTooLongException.class, () -> userService.addUser(tooLongPassword));

        verify(userRepository).existsByEmail("new@example.com");
        verifyNoMoreInteractions(userRepository);
        verifyNoInteractions(passwordEncoder, eventPublisher);
    }

    @Test
    void getAllUsers_ShouldReturnListOfUsersDTO() {
        when(userRepository.findAllWithOrders()).thenReturn(List.of(user));

        List<UserDTO> usersDTOList = userService.getAllUsers();

        assertNotNull(usersDTOList);
        assertEquals(1, usersDTOList.size());
    }

    @Test
    void getCurrentUser_ShouldLoadOnlyUserDetails() {
        mockCurrentUser(user);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        CurrentUserResponseDTO result = userService.getCurrentUser();

        assertEquals(user.getIdUser(), result.id());
        assertEquals(user.getEmail(), result.email());
        verify(userRepository).findById(1L);
        verify(userRepository, never()).findByIdWithOrders(anyLong());
    }

    @Test
    void getUserById_ShouldReturnUserDTO_WhenAuthorized() {
        Order order = OrderTestEntities.createOrder();
        order.getOffer().setKind("Changed after booking");
        order.getOffer().setDurationMinutes(175);
        order.getOffer().setBufferMinutes(25);
        order.getOffer().setCost(java.math.BigDecimal.ONE);
        user.setUserOrders(List.of(order));
        User adminUser = UserTestEntities.createAdminUser();
        mockCurrentUser(adminUser);

        when(userRepository.findByIdWithOrders(1L)).thenReturn(Optional.of(user));

        UserDTO result = userService.getUserById(1L);

        assertNotNull(result);
        assertEquals(1, result.userOrders().size());
        BookedOfferDTO booked = result.userOrders().getFirst().offer();
        assertEquals(order.getOffer().getIdOffer(), booked.idOffer());
        assertEquals(order.getBookedOffer().getName(), booked.kind());
        assertEquals(order.getBookedOffer().getPrice(), booked.cost());
        assertEquals(order.getBookedOffer().getDurationMinutes(), booked.durationMinutes());
        assertEquals(order.getBookedOffer().getBufferMinutes(), booked.bufferMinutes());
        assertEquals(booked.durationMinutes() + booked.bufferMinutes(), booked.getTotalMinutes());
        verify(userRepository).findByIdWithOrders(1L);
    }

    @Test
    void getUserById_ThrowsException_WhenUnauthorized() {
        User regularUser = UserTestEntities.createRegularUser(2L);
        mockCurrentUser(regularUser);

        assertThrows(AccessDeniedException.class, () -> userService.getUserById(1L));
    }

    @Test
    void updateUser_ShouldUpdateFields_WhenValid() {
        Order order = OrderTestEntities.createOrder();
        user.setUserOrders(List.of(order));
        UserProfileUpdateRequestDTO updatedUser = UserTestEntities.createUserProfileUpdateRequestDTO();
        mockCurrentUser(user);

        when(userRepository.findByIdWithOrders(1L)).thenReturn(Optional.of(user));
        when(userRepository.saveAndFlush(any(User.class))).thenReturn(user);

        UserDTO result = userService.updateUser(updatedUser, 1L);

        assertNotNull(result);
        assertEquals(1, result.userOrders().size());
        BookedOfferDTO booked = result.userOrders().getFirst().offer();
        assertEquals(order.getOffer().getIdOffer(), booked.idOffer());
        assertEquals(order.getBookedOffer().getName(), booked.kind());
        assertEquals(order.getBookedOffer().getPrice(), booked.cost());
        assertEquals(order.getBookedOffer().getDurationMinutes(), booked.durationMinutes());
        assertEquals(order.getBookedOffer().getBufferMinutes(), booked.bufferMinutes());
        assertEquals(booked.durationMinutes() + booked.bufferMinutes(), booked.getTotalMinutes());
        assertEquals("Jane", result.firstname());
        assertEquals("Smith", result.lastname());
        assertEquals("jane@smith.com", result.email());

        assertEquals("Jane", user.getFirstname());
        assertEquals("Smith", user.getLastname());
        assertEquals("jane@smith.com", user.getEmail());
        assertEquals("encoded_password", user.getPassword());

        verify(userRepository).findByIdWithOrders(1L);
        verify(userRepository).saveAndFlush(user);
        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(eventPublisher, times(1)).publishEvent(audit.capture());
        AuditEvent event = audit.getValue();
        assertEquals(ActionType.USER_UPDATED, event.action());
        assertEquals(EntityType.USER, event.entityType());
        assertEquals("1", event.entityId());
        assertEquals(json.readTree("""
                {"email":"jane@smith.com","firstname":"Jane","lastname":"Smith"}
                """), json.readTree(event.detailsJson()));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void updateUser_ShouldThrowNoSuchElement_WhenUserNotFound() {
        Long nonExistingId = 999L;
        UserProfileUpdateRequestDTO updatedUser = UserTestEntities.createUserProfileUpdateRequestDTO();
        User adminUser = UserTestEntities.createAdminUser();
        mockCurrentUser(adminUser);

        when(userRepository.findByIdWithOrders(nonExistingId)).thenReturn(Optional.empty());

        assertThrows(UserNotFoundException.class, () -> userService.updateUser(updatedUser, nonExistingId));

        verify(userRepository, times(1)).findByIdWithOrders(nonExistingId);
        verify(userRepository, never()).save(any(User.class));
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void deleteUserById_ShouldThrowException_WhenDeletingSelf() {
        mockCurrentUser(user);

        assertThrows(
                SelfDeletionException.class,
                () -> userService.deleteUserById(1L)
        );

        verifyNoInteractions(userRepository, orderRepository, passwordResetTokenRepository);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void refusesDeletionWithoutPublishingAnEventWhenTheAccountHasOrders() {
        mockCurrentUser(UserTestEntities.createAdminUser());
        when(userRepository.findForUpdateByIdUser(1L)).thenReturn(Optional.of(user));
        when(orderRepository.existsByUser_IdUser(1L)).thenReturn(true);

        assertThrows(UserDeletionNotAllowedException.class, () -> userService.deleteUserById(1L));

        verify(userRepository, never()).delete(any(User.class));
        verifyNoInteractions(eventPublisher, passwordResetTokenRepository);
    }

    @Test
    void deleteUserById_ShouldDelete_WhenAdminDeletesOtherUser() {
        User adminUser = UserTestEntities.createAdminUser();
        mockCurrentUser(adminUser);

        user.setIdUser(2L);
        when(userRepository.findForUpdateByIdUser(2L)).thenReturn(Optional.of(user));

        userService.deleteUserById(2L);

        verify(userRepository).delete(user);
        verify(eventPublisher, times(1)).publishEvent(any(AuditEvent.class));
    }

    private void mockCurrentUser(User user) {
        when(currentUserProvider.getCurrentUser())
                .thenReturn(new AuthenticatedUser(
                        user.getIdUser(),
                        user.getRole()));
    }
}
