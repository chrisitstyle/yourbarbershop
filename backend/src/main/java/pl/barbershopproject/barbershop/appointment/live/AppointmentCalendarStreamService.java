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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;
import static pl.barbershopproject.barbershop.audit.enums.ActionType.USER_DELETED;
import static pl.barbershopproject.barbershop.audit.enums.ActionType.USER_UPDATED;

/**
 * Streams committed calendar changes to authenticated administrators on this application instance.
 * Each connection has its own bounded queue and writer. Role checks cover all connected users
 * in one query and close the checked connections if authorization cannot be verified.
 */
@Service
@Slf4j
public class AppointmentCalendarStreamService {

    private static final int MAX_PER_ADMIN = 5;
    private static final int MAX_CONNECTIONS = 256;
    private static final int QUEUE_CAPACITY = 32;
    private static final int ROLE_CHECK_SECONDS = 30;
    private static final int HEARTBEAT_SECONDS = 15;

    private static final Frame RESYNC = new Frame("resync", "");
    private static final Frame CLOSE = new Frame("close", "");

    private final boolean enabled;
    private final Clock clock;
    private final UserRepository userRepository;
    private final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService roleChecks = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("calendar-role-check").factory());
    private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Starts periodic role checks only when calendar streaming is enabled.
     *
     * @param enabled whether this instance accepts streams and periodically rechecks roles
     * @param clock time source for token expiry and emitter timeouts
     * @param userRepository source of current administrator IDs
     */
    public AppointmentCalendarStreamService(@Value("${application.calendar.sse.enabled:true}") boolean enabled,
                                             Clock clock, UserRepository userRepository) {
        this.enabled = enabled;
        this.clock = clock;
        this.userRepository = userRepository;

        if (enabled) {
            roleChecks.scheduleWithFixedDelay(this::checkRoles, ROLE_CHECK_SECONDS, ROLE_CHECK_SECONDS, SECONDS);
        }
    }

    /**
     * Checks the feature flag independently of remaining connection capacity.
     *
     * @return true when this instance is configured to stream calendar changes
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * Opens a stream for an administrator authenticated by the caller. The token lifetime
     * bounds the emitter timeout (minimum one millisecond). The writer checks expiration
     * before each send, so an already expired token receives no events.
     *
     * @param userId authenticated administrator ID
     * @param expiresAt expiration instant of the token used to open the connection
     * @return the emitter, or null when disabled, shut down, or at the limit of
     *         {@value #MAX_PER_ADMIN} streams per administrator or {@value #MAX_CONNECTIONS} per instance
     */
    public synchronized SseEmitter open(long userId, Instant expiresAt) {
        if (!enabled || writers.isShutdown() || clients.size() >= MAX_CONNECTIONS
                || clients.stream().filter(client -> client.userId == userId).count() >= MAX_PER_ADMIN) {
            return null;
        }

        var client = new Client(userId, expiresAt);
        client.emitter.onCompletion(client::disconnect);
        client.emitter.onTimeout(client::disconnect);
        client.emitter.onError(error -> client.disconnect());

        clients.add(client);
        writers.execute(client::write);
        return client.emitter;
    }

    /**
     * Broadcasts a committed appointment change when there are subscribers.
     * Edits without a version or payment change produce no frame.
     *
     * @param event changes aggregated for one appointment in the committed transaction
     */
    @TransactionalEventListener(phase = AFTER_COMMIT)
    public void changed(AppointmentCalendarChangedEvent event) {
        if (clients.isEmpty()) {
            return;
        }

        var change = event.committed();
        if (change != null) {
            broadcast(new Frame("appointment-changed", change));
        }
    }

    /**
     * Requests a fresh calendar after a user update or deletion commits.
     *
     * @param event audit event whose action determines whether to request a refresh
     */
    @TransactionalEventListener(phase = AFTER_COMMIT)
    public void profileChanged(AuditEvent event) {
        if (event.action() == USER_UPDATED || event.action() == USER_DELETED) {
            broadcast(RESYNC);
        }
    }

    void broadcast(Frame frame) {
        clients.forEach(client -> client.enqueue(frame));
    }

    void checkRoles() {
        Set<Client> connectedClients = Set.copyOf(clients);
        if (connectedClients.isEmpty()) {
            return;
        }

        try {
            Set<Long> connectedUserIds = connectedClients.stream()
                    .map(client -> client.userId)
                    .collect(Collectors.toSet());
            Set<Long> adminIds = Set.copyOf(userRepository.findIdsWithRole(connectedUserIds, Role.ADMIN));

            connectedClients.stream()
                    .filter(client -> !adminIds.contains(client.userId))
                    .forEach(Client::disconnect);
        } catch (RuntimeException error) {
            log.warn("Closing calendar streams after role check failed", error);
            connectedClients.forEach(Client::disconnect);
        }
    }

    @PreDestroy
    synchronized void close() {
        roleChecks.shutdownNow();
        clients.forEach(Client::disconnect);
        writers.shutdownNow();
    }

    /** Named SSE payload or an internal signal to the connection writer. */
    record Frame(String name, Object data) {}

    /** Only the connection's own virtual thread writes to its emitter. */
    private final class Client {

        private final long userId;
        private final Instant expiresAt;
        private final SseEmitter emitter;
        private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        private volatile boolean closed;

        Client(long userId, Instant expiresAt) {
            this.userId = userId;
            this.expiresAt = expiresAt;
            emitter = new SseEmitter(Math.max(1, Duration.between(clock.instant(), expiresAt).toMillis()));
        }

        /** Replace a full backlog with a refresh request. Disconnect if that request also stalls. */
        synchronized void enqueue(Frame frame) {
            if (closed || queue.offer(frame)) {
                return;
            }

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
                while (!closed && clock.instant().isBefore(expiresAt)) {
                    if (frame == CLOSE) {
                        break;
                    }
                    if (frame == null) {
                        frame = new Frame("heartbeat", "");
                    }

                    var item = SseEmitter.event().name(frame.name()).data(frame.data());
                    if (frame.data() instanceof AppointmentCalendarChangedEvent.Change) {
                        item.id(UUID.randomUUID().toString());
                    }
                    emitter.send(item);
                    frame = queue.poll(HEARTBEAT_SECONDS, SECONDS);
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalStateException error) {
                // The servlet container handles async dispatch on a failed write.
                failed = true;
            } finally {
                clients.remove(this);
                if (!failed) {
                    emitter.complete();
                }
            }
        }
    }
}
