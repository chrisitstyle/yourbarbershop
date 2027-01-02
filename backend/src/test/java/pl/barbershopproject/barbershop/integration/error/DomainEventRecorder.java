package pl.barbershopproject.barbershop.integration.error;

import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Records domain events published by any thread, including those of a transaction that is rolled back.
 * Events that reach the listeners running after the commit are additionally available as committed events.
 * A test registers the recorder in the application context and removes it afterwards.
 */
final class DomainEventRecorder implements ApplicationListener<ApplicationEvent> {

    private final List<Object> publishedEvents = new CopyOnWriteArrayList<>();
    private final List<Object> committedEvents = new CopyOnWriteArrayList<>();

    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        if (event instanceof PayloadApplicationEvent<?> payloadEvent
                && payloadEvent.getPayload().getClass().getPackageName().startsWith("pl.barbershopproject")) {
            publishedEvents.add(payloadEvent.getPayload());
            recordAfterCommit(payloadEvent.getPayload());
        }
    }

    /** @return events in publication order */
    List<Object> publishedEvents() {
        return List.copyOf(publishedEvents);
    }

    /** @return events of committed transactions and events published outside a transaction */
    List<Object> committedEvents() {
        return List.copyOf(committedEvents);
    }

    /** Forgets the published events. Committed events remain, because their asynchronous effects can still appear. */
    void clear() {
        publishedEvents.clear();
    }

    private void recordAfterCommit(Object event) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            committedEvents.add(event);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    committedEvents.add(event);
                }
            }
        });
    }
}
