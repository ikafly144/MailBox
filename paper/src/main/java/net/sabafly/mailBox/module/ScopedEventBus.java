package net.sabafly.mailBox.module;

import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.EventPriority;
import net.sabafly.mailbox.api.event.EventSubscription;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * {@link EventBus} wrapper scoped to a single module so all subscriptions are
 * cleanly released when the module is disabled.
 */
@NullMarked
public final class ScopedEventBus implements EventBus {

    private final EventBus delegate;
    private final Set<EventSubscription> subscriptions = ConcurrentHashMap.newKeySet();

    public ScopedEventBus(EventBus delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public <E extends MailBoxEvent> EventSubscription subscribe(
            Class<E> eventType,
            EventPriority priority,
            Consumer<E> listener) {
        EventSubscription raw = delegate.subscribe(eventType, priority, listener);
        TrackedSubscription tracked = new TrackedSubscription(raw);
        subscriptions.add(tracked);
        return tracked;
    }

    @Override
    public <E extends MailBoxEvent> E post(E event) {
        return delegate.post(event);
    }

    public void unsubscribeAll() {
        List<EventSubscription> snapshot = new ArrayList<>(subscriptions);
        subscriptions.clear();
        for (EventSubscription sub : snapshot) {
            sub.unsubscribe();
        }
    }

    private final class TrackedSubscription implements EventSubscription {
        private final EventSubscription inner;

        TrackedSubscription(EventSubscription inner) {
            this.inner = inner;
        }

        @Override
        public void unsubscribe() {
            subscriptions.remove(this);
            inner.unsubscribe();
        }

        @Override
        public boolean isActive() {
            return inner.isActive();
        }
    }
}
