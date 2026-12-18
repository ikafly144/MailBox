package net.sabafly.mailbox.common.module;

import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.EventPriority;
import net.sabafly.mailbox.api.event.EventSubscription;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * {@link EventBus} wrapper scoped to a single module lifecycle phase so all
 * subscriptions are cleanly released and further registrations are rejected
 * once the scope is closed.
 */
@NullMarked
public final class ScopedEventBus implements EventBus {

    private final EventBus delegate;
    private final Object lock = new Object();
    private final Set<TrackedSubscription> subscriptions = new LinkedHashSet<>();
    private boolean closed;

    public ScopedEventBus(EventBus delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public <E extends MailBoxEvent> EventSubscription subscribe(
            Class<E> eventType,
            EventPriority priority,
            Consumer<E> listener) {
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("Cannot subscribe to a closed module event scope");
            }
            EventSubscription raw = delegate.subscribe(eventType, priority, listener);
            TrackedSubscription tracked = new TrackedSubscription(raw);
            subscriptions.add(tracked);
            return tracked;
        }
    }

    @Override
    public <E extends MailBoxEvent> E post(E event) {
        return delegate.post(event);
    }

    /**
     * Closes this scope and unsubscribes all active subscriptions registered
     * through it. Any subsequent calls to {@link #subscribe} will throw
     * {@link IllegalStateException}.
     */
    public void close() {
        List<TrackedSubscription> snapshot;
        synchronized (lock) {
            if (closed && subscriptions.isEmpty()) {
                return;
            }
            closed = true;
            snapshot = new ArrayList<>(subscriptions);
            subscriptions.clear();
        }
        for (TrackedSubscription sub : snapshot) {
            sub.inner.unsubscribe();
        }
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    private final class TrackedSubscription implements EventSubscription {
        private final EventSubscription inner;

        TrackedSubscription(EventSubscription inner) {
            this.inner = inner;
        }

        @Override
        public void unsubscribe() {
            synchronized (lock) {
                subscriptions.remove(this);
            }
            inner.unsubscribe();
        }

        @Override
        public boolean isActive() {
            return inner.isActive();
        }
    }
}
