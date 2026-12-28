package pl.barbershopproject.barbershop.appointment.live;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AppointmentCalendarStreamServiceTest {
    @Test
    void limitsConnectionsAndChecksDistinctAdminsWithOneQuery() {
        var users = mock(UserRepository.class);
        var streams = new AppointmentCalendarStreamService(true, Clock.systemUTC(), users);
        var expires = Instant.now().plusSeconds(120);
        try {
            for (int i = 0; i < 5; i++) assertThat(streams.open(1, expires)).isNotNull();
            assertThat(streams.open(1, expires)).isNull();
            assertThat(streams.open(2, expires)).isNotNull();
            when(users.findIdsWithRole(Set.of(1L, 2L), Role.ADMIN)).thenReturn(List.of(1L));
            streams.checkRoles();
            verify(users).findIdsWithRole(Set.of(1L, 2L), Role.ADMIN);
            verifyNoMoreInteractions(users);
        } finally {
            streams.close();
        }
    }

    @Test
    void blockedWriterDoesNotDelayOtherClientsAndResyncsAfterOverflow() throws Exception {
        var streams = new AppointmentCalendarStreamService(true, Clock.systemUTC(), mock(UserRepository.class));
        var release = new CountDownLatch(1);
        var received = new CountDownLatch(1);
        var resynced = new CountDownLatch(1);
        try (var emitters = mockConstruction(SseEmitter.class, (emitter, context) -> {
            boolean slow = context.getCount() == 1;
            doAnswer(call -> {
                SseEmitter.SseEventBuilder event = call.getArgument(0);
                for (var part : event.build()) {
                    String data = part.getData().toString();
                    if (slow && data.contains("event:ready")) release.await();
                    if (slow && data.contains("event:resync")) resynced.countDown();
                    if (!slow && data.contains("event:appointment-changed")) received.countDown();
                }
                return null;
            }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        })) {
            var expires = Instant.now().plusSeconds(120);
            streams.open(1, expires);
            streams.open(2, expires);
            assertThat(emitters.constructed()).hasSize(2);
            var change = new AppointmentCalendarStreamService.Frame("appointment-changed", "test");
            streams.broadcast(change);
            assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 32; i++) streams.broadcast(change);
            release.countDown();
            assertThat(resynced.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            streams.close();
        }
    }

    @Test
    void disabledServiceHasNoWorkersOrSql() {
        var users = mock(UserRepository.class);
        var streams = new AppointmentCalendarStreamService(false, Clock.systemUTC(), users);
        try {
            assertThat(streams.open(1, Instant.now().plusSeconds(60))).isNull();
            streams.checkRoles();
            verifyNoInteractions(users);
        } finally {
            streams.close();
        }
    }
}
