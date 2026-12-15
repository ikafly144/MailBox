package net.sabafly.mailBox.service;

import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.EventPriority;
import net.sabafly.mailbox.api.event.EventSubscription;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Thread-safe, priority-ordered {@link EventBus} implementation.
 */
@NullMarked
public final class EventBusImpl implements EventBus {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventBusImpl.class);

    private final Map<Class<?>, CopyOnWriteArrayList<RegisteredListener<?>>> listenersByType = new ConcurrentHashMap<>();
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
        CopyOnWriteArrayList<RegisteredListener<?>> list = listenersByType.computeIfAbsent(
                eventType, _ -> new CopyOnWriteArrayList<>());
        synchronized (list) {
            List<RegisteredListener<?>> updated = new ArrayList<>(list);
            updated.add(entry);
            updated.sort(Comparator
                    .comparingInt((RegisteredListener<?> l) -> l.priority.ordinal())
                    .thenComparingLong(l -> l.order));
            list.clear();
            list.addAll(updated);
        }
        return new SubscriptionImpl(list, entry);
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
        List<RegisteredListener<?>> direct = listenersByType.get(eventClass);
        // Fast path: only exact class listeners registered
        List<RegisteredListener<?>> all = null;
        for (Map.Entry<Class<?>, CopyOnWriteArrayList<RegisteredListener<?>>> entry : listenersByType.entrySet()) {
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
            return direct != null ? direct : List.of();
        }
        all.sort(Comparator
                .comparingInt((RegisteredListener<?> l) -> l.priority.ordinal())
                .thenComparingLong(l -> l.order));
        return all;
    }

    public void clear() {
        listenersByType.values().forEach(list -> list.forEach(l -> l.active.set(false)));
        listenersByType.clear();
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

    private static final class SubscriptionImpl implements EventSubscription {
        private final CopyOnWriteArrayList<RegisteredListener<?>> list;
        private final RegisteredListener<?> entry;

        SubscriptionImpl(CopyOnWriteArrayList<RegisteredListener<?>> list, RegisteredListener<?> entry) {
            this.list = list;
            this.entry = entry;
        }

        @Override
        public void unsubscribe() {
            if (entry.active.compareAndSet(true, false)) {
                synchronized (list) {
                    list.remove(entry);
                }
            }
        }

        @Override
        public boolean isActive() {
            return entry.active.get();
        }
    }
}
