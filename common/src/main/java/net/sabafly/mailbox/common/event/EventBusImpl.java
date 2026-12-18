package net.sabafly.mailbox.common.event;

import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.EventPriority;
import net.sabafly.mailbox.api.event.EventSubscription;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Thread-safe, priority-ordered {@link EventBus} implementation.
 */
@NullMarked
public final class EventBusImpl implements EventBus {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventBusImpl.class);
    private static final Comparator<RegisteredListener<?>> LISTENER_ORDER = Comparator
            .comparingInt((RegisteredListener<?> l) -> l.priority.ordinal())
            .thenComparingLong(l -> l.order);

    private final Object lock = new Object();
    private final Map<Class<?>, List<RegisteredListener<?>>> listenersByType = new HashMap<>();
    private final AtomicLong registrationSequence = new AtomicLong();

    @Override
    public <E extends MailBoxEvent> EventSubscription subscribe(
            Class<E> eventType,
            EventPriority priority,
            Consumer<E> listener) {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(listener, "listener");

        RegisteredListener<E> entry = new RegisteredListener<>(
                eventType, priority, registrationSequence.incrementAndGet(), listener);
        synchronized (lock) {
            List<RegisteredListener<?>> list = listenersByType.computeIfAbsent(eventType, _ -> new ArrayList<>());
            list.add(entry);
            list.sort(LISTENER_ORDER);
        }
        return new SubscriptionImpl(entry);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <E extends MailBoxEvent> E post(E event) {
        Objects.requireNonNull(event, "event");
        List<RegisteredListener<?>> matching = collectMatchingListeners(event.getClass());
        for (RegisteredListener<?> raw : matching) {
            if (!raw.active.get()) {
                continue;
            }
            RegisteredListener<E> listener = (RegisteredListener<E>) raw;
            try {
                listener.consumer.accept(event);
            } catch (Throwable t) {
                LOGGER.error("Unhandled exception in MailBox EventBus listener for {}",
                        event.getClass().getSimpleName(), t);
            }
        }
        return event;
    }

    private List<RegisteredListener<?>> collectMatchingListeners(Class<?> eventClass) {
        synchronized (lock) {
            List<RegisteredListener<?>> direct = listenersByType.get(eventClass);
            List<RegisteredListener<?>> all = null;
            for (Map.Entry<Class<?>, List<RegisteredListener<?>>> entry : listenersByType.entrySet()) {
                Class<?> registeredType = entry.getKey();
                if (registeredType == eventClass) {
                    continue;
                }
                if (registeredType.isAssignableFrom(eventClass) && !entry.getValue().isEmpty()) {
                    if (all == null) {
                        all = new ArrayList<>(direct != null ? direct : List.of());
                    }
                    all.addAll(entry.getValue());
                }
            }
            if (all == null) {
                return direct != null ? List.copyOf(direct) : List.of();
            }
            all.sort(LISTENER_ORDER);
            return all;
        }
    }

    public void clear() {
        synchronized (lock) {
            listenersByType.values().forEach(list -> list.forEach(l -> l.active.set(false)));
            listenersByType.clear();
        }
    }

    private void removeEntry(RegisteredListener<?> entry) {
        synchronized (lock) {
            List<RegisteredListener<?>> list = listenersByType.get(entry.eventType);
            if (list != null) {
                list.remove(entry);
                if (list.isEmpty()) {
                    listenersByType.remove(entry.eventType);
                }
            }
        }
    }

    private static final class RegisteredListener<E extends MailBoxEvent> {
        final Class<E> eventType;
        final EventPriority priority;
        final long order;
        final Consumer<E> consumer;
        final AtomicBoolean active = new AtomicBoolean(true);

        RegisteredListener(Class<E> eventType, EventPriority priority, long order, Consumer<E> consumer) {
            this.eventType = eventType;
            this.priority = priority;
            this.order = order;
            this.consumer = consumer;
        }
    }

    private final class SubscriptionImpl implements EventSubscription {
        private final RegisteredListener<?> entry;

        SubscriptionImpl(RegisteredListener<?> entry) {
            this.entry = entry;
        }

        @Override
        public void unsubscribe() {
            if (entry.active.compareAndSet(true, false)) {
                removeEntry(entry);
            }
        }

        @Override
        public boolean isActive() {
            return entry.active.get();
        }
    }
}
