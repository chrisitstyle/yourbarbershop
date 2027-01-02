package pl.barbershopproject.barbershop.integration.error;

import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Records domain events published by any thread, including those of a transaction that is rolled back.
 * A test registers it in the application context and removes it afterwards.
 */
final class DomainEventRecorder implements ApplicationListener<ApplicationEvent> {

    private final List<Object> publishedEvents = new CopyOnWriteArrayList<>();

    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        if (event instanceof PayloadApplicationEvent<?> payloadEvent
                && payloadEvent.getPayload().getClass().getPackageName().startsWith("pl.barbershopproject")) {
            publishedEvents.add(payloadEvent.getPayload());
        }
    }

    /** @return events in publication order */
    List<Object> publishedEvents() {
        return List.copyOf(publishedEvents);
    }

    void clear() {
        publishedEvents.clear();
    }
}
