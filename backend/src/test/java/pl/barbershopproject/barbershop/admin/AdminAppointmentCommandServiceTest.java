package pl.barbershopproject.barbershop.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationResponse;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCustomerRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingRequest;
import pl.barbershopproject.barbershop.admin.dto.AdminReschedulingResponse;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestHasher;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRequestManager;
import pl.barbershopproject.barbershop.idempotency.IdempotencyRetryExecutor;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestCollisionException;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.Role;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Checks compatibility with pre-extraction hashes and limits collision retry to key registration. */
class AdminAppointmentCommandServiceTest {

    private static final String IDEMPOTENCY_KEY = "admin-key";
    private static final UserPrincipal ADMIN_PRINCIPAL =
            new UserPrincipal(7L, "admin@example.com", "", Role.ADMIN);
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 28, 9, 5);

    // Captured with the original field sequences. The guest name deliberately includes whitespace.
    private static final String REGISTERED_HASH = "edbd6e57562a1fb80e06cda026d18ab729963543327234d7e52ef6e793db995a";
    private static final String GUEST_HASH = "dec3aa6404795abbbcade271ed5d8875fd64558295d6a5f4174d21f79f2299af";
    private static final String ORDER_MOVE_HASH = "a578bfb3e9c580328a90e5971ade517b775212aa810439155a087b85456d5ed3";
    private static final String GUEST_MOVE_HASH = "172414e34550d456ca1d33910e63a520729a7c771f07a0fd077077400ad7b093";

    private final IdempotencyRequestManager requestManager = mock(IdempotencyRequestManager.class);
    private final AdminAppointmentCreationService creationService = mock(AdminAppointmentCreationService.class);
    private final AppointmentReschedulingService reschedulingService = mock(AppointmentReschedulingService.class);

    private final AdminAppointmentCommandService commandService = new AdminAppointmentCommandService(
            new IdempotencyRequestHasher(), requestManager, new IdempotencyRetryExecutor(),
            creationService, reschedulingService);

    @Test
    void registeredBookingRetriesOnlyRegistrationWithTheSameKeyHashAndOwner() {
        AdminAppointmentCustomerRequestDTO customer = new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.REGISTERED, 27L, null, null, null, null);
        AdminAppointmentCreationRequestDTO request = new AdminAppointmentCreationRequestDTO(19L, START, false, customer);
        AdminAppointmentCreationResponse createdAppointment = mock(AdminAppointmentCreationResponse.class);

        when(requestManager.registerAdminAppointment(IDEMPOTENCY_KEY, REGISTERED_HASH, ADMIN_PRINCIPAL.userId()))
                .thenThrow(collision()).thenReturn(51L);
        when(creationService.create(51L, request, ADMIN_PRINCIPAL)).thenReturn(createdAppointment);

        assertThat(commandService.create(IDEMPOTENCY_KEY, request, ADMIN_PRINCIPAL)).isSameAs(createdAppointment);

        verify(requestManager, times(2)).registerAdminAppointment(
                IDEMPOTENCY_KEY, REGISTERED_HASH, ADMIN_PRINCIPAL.userId());
        verify(creationService).create(51L, request, ADMIN_PRINCIPAL);
    }

    @Test
    void guestBookingHashesTheOriginalContactFieldsBeforeNormalization() {
        AdminAppointmentCustomerRequestDTO customer = new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.GUEST, null, " Łukasz ", "Żak", "500600700", "guest@example.com");
        AdminAppointmentCreationRequestDTO request = new AdminAppointmentCreationRequestDTO(19L, START, true, customer);
        when(requestManager.registerAdminAppointment(IDEMPOTENCY_KEY, GUEST_HASH, ADMIN_PRINCIPAL.userId()))
                .thenReturn(52L);

        commandService.create(IDEMPOTENCY_KEY, request, ADMIN_PRINCIPAL);

        verify(creationService).create(52L, request, ADMIN_PRINCIPAL);
    }

    @ParameterizedTest
    @CsvSource({"order, true, " + ORDER_MOVE_HASH, "guest-order, false, " + GUEST_MOVE_HASH})
    void moveKeepsTheOriginalHashAndDelegatesOnceAfterCollision(
            String orderType, boolean sendNotification, String expectedHash) {
        AdminReschedulingRequest request = new AdminReschedulingRequest(START.plusHours(1), 3L, sendNotification);
        AdminReschedulingResponse rescheduledAppointment = mock(AdminReschedulingResponse.class);

        when(requestManager.registerRescheduling(IDEMPOTENCY_KEY, expectedHash, ADMIN_PRINCIPAL.userId()))
                .thenThrow(collision()).thenReturn(53L);
        when(reschedulingService.move(53L, orderType, 42L, request, ADMIN_PRINCIPAL))
                .thenReturn(rescheduledAppointment);

        assertThat(commandService.move(IDEMPOTENCY_KEY, orderType, 42L, request, ADMIN_PRINCIPAL))
                .isSameAs(rescheduledAppointment);

        verify(requestManager, times(2)).registerRescheduling(IDEMPOTENCY_KEY, expectedHash, ADMIN_PRINCIPAL.userId());
        verify(reschedulingService).move(53L, orderType, 42L, request, ADMIN_PRINCIPAL);
    }

    @Test
    void repeatedRegistrationCollisionStopsBeforeAnyMove() {
        AdminReschedulingRequest request = new AdminReschedulingRequest(START.plusHours(1), 3L, true);
        when(requestManager.registerRescheduling(IDEMPOTENCY_KEY, ORDER_MOVE_HASH, ADMIN_PRINCIPAL.userId()))
                .thenThrow(collision());

        assertThatThrownBy(() -> commandService.move(IDEMPOTENCY_KEY, "order", 42L, request, ADMIN_PRINCIPAL))
                .isInstanceOf(IdempotencyConflictException.class);

        verify(requestManager, times(2)).registerRescheduling(
                IDEMPOTENCY_KEY, ORDER_MOVE_HASH, ADMIN_PRINCIPAL.userId());
        verifyNoInteractions(reschedulingService);
    }

    @Test
    void aFailureAfterRegistrationCannotRestartTheCommand() {
        AdminReschedulingRequest request = new AdminReschedulingRequest(START.plusHours(1), 3L, true);
        IdempotencyRequestCollisionException failure = collision();
        when(requestManager.registerRescheduling(IDEMPOTENCY_KEY, ORDER_MOVE_HASH, ADMIN_PRINCIPAL.userId()))
                .thenReturn(54L);
        when(reschedulingService.move(54L, "order", 42L, request, ADMIN_PRINCIPAL)).thenThrow(failure);

        assertThatThrownBy(() -> commandService.move(IDEMPOTENCY_KEY, "order", 42L, request, ADMIN_PRINCIPAL))
                .isSameAs(failure);

        verify(requestManager).registerRescheduling(IDEMPOTENCY_KEY, ORDER_MOVE_HASH, ADMIN_PRINCIPAL.userId());
        verify(reschedulingService).move(54L, "order", 42L, request, ADMIN_PRINCIPAL);
    }

    private IdempotencyRequestCollisionException collision() {
        return new IdempotencyRequestCollisionException("Concurrent registration", null);
    }
}
