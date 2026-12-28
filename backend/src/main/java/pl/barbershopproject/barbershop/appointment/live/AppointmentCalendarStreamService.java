package pl.barbershopproject.barbershop.appointment.live;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.barbershopproject.barbershop.audit.event.AuditEvent;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.user.UserRepository;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;
import static pl.barbershopproject.barbershop.audit.enums.ActionType.USER_DELETED;
import static pl.barbershopproject.barbershop.audit.enums.ActionType.USER_UPDATED;

@Service
@Slf4j
public class AppointmentCalendarStreamService {
    private static final int MAX_PER_ADMIN = 5;
    private static final int MAX_CONNECTIONS = 256;
    private static final Frame RESYNC = new Frame("resync", "");
    private static final Frame CLOSE = new Frame("close", "");
    private final boolean enabled;
    private final Clock clock;
    private final UserRepository users;
    private final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService checks = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("calendar-role-check").factory());
    private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();

    public AppointmentCalendarStreamService(@Value("${application.calendar.sse.enabled:true}") boolean enabled,
                                             Clock clock, UserRepository users) {
        this.enabled = enabled;
        this.clock = clock;
        this.users = users;
        if (enabled) checks.scheduleWithFixedDelay(this::checkRoles, 30, 30, SECONDS);
    }

    public boolean enabled() {
        return enabled;
    }

    public synchronized SseEmitter open(long userId, Instant expires) {
        if (!enabled || writers.isShutdown() || clients.size() >= MAX_CONNECTIONS ||
                clients.stream().filter(c -> c.userId == userId).count() >= MAX_PER_ADMIN) return null;
        var client = new Client(userId, expires);
        client.emitter.onCompletion(client::disconnect);
        client.emitter.onTimeout(client::disconnect);
        client.emitter.onError(error -> client.disconnect());
        clients.add(client);
        writers.execute(client::write);
        return client.emitter;
    }

    @TransactionalEventListener(phase = AFTER_COMMIT)
    public void changed(AppointmentCalendarChangedEvent event) {
        if (clients.isEmpty()) return;
        var change = event.committed();
        if (change != null) broadcast(new Frame("appointment-changed", change));
    }

    @TransactionalEventListener(phase = AFTER_COMMIT)
    public void profileChanged(AuditEvent event) {
        if (event.action() == USER_UPDATED || event.action() == USER_DELETED) broadcast(RESYNC);
    }

    void broadcast(Frame frame) {
        clients.forEach(client -> client.enqueue(frame));
    }

    void checkRoles() {
        var snapshot = Set.copyOf(clients);
        if (snapshot.isEmpty()) return;
        try {
            var ids = snapshot.stream().map(c -> c.userId).collect(Collectors.toSet());
            var admins = Set.copyOf(users.findIdsWithRole(ids, Role.ADMIN));
            snapshot.stream().filter(c -> !admins.contains(c.userId)).forEach(Client::disconnect);
        } catch (RuntimeException error) {
            log.warn("Closing calendar streams after role check failed", error);
            snapshot.forEach(Client::disconnect);
        }
    }

    @PreDestroy
    synchronized void close() {
        checks.shutdownNow();
        clients.forEach(Client::disconnect);
        writers.shutdownNow();
    }

    record Frame(String name, Object data) {}

    // Admission bounds the number of writers. Only the client's own virtual thread performs I/O.
    private final class Client {
        private final long userId;
        private final Instant expires;
        private final SseEmitter emitter;
        private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(32);
        private volatile boolean closed;

        Client(long userId, Instant expires) {
            this.userId = userId;
            this.expires = expires;
            emitter = new SseEmitter(Math.max(1, Duration.between(clock.instant(), expires).toMillis()));
        }

        synchronized void enqueue(Frame frame) {
            if (closed || queue.offer(frame)) return;
            if (queue.contains(RESYNC)) {
                disconnect();
                return;
            }
            queue.clear();
            queue.offer(RESYNC);
        }

        synchronized void disconnect() {
            closed = true;
            queue.clear();
            queue.offer(CLOSE);
        }

        void write() {
            boolean failed = false;
            try {
                Frame frame = new Frame("ready", "");
                while (!closed && clock.instant().isBefore(expires)) {
                    if (frame == CLOSE) break;
                    if (frame == null) frame = new Frame("heartbeat", "");
                    var item = SseEmitter.event().name(frame.name()).data(frame.data());
                    if (frame.data() instanceof AppointmentCalendarChangedEvent.Change) {
                        item.id(UUID.randomUUID().toString());
                    }
                    emitter.send(item);
                    frame = queue.poll(15, SECONDS);
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalStateException error) {
                // The servlet container handles async dispatch on a failed write.
                failed = true;
            } finally {
                clients.remove(this);
                if (!failed) emitter.complete();
            }
        }
    }
}
