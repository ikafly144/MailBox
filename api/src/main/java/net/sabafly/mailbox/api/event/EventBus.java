package net.sabafly.mailbox.api.event;

import java.util.function.Consumer;

/**
 * Platform-independent event bus for subscribing to MailBox lifecycle events.
 */
public interface EventBus {

    /**
     * Subscribes to events of the given type at {@link EventPriority#NORMAL}.
     */
    default <E extends MailBoxEvent> EventSubscription subscribe(Class<E> eventType, Consumer<E> listener) {
        return subscribe(eventType, EventPriority.NORMAL, listener);
    }

    /**
     * Subscribes to events of the given type at the specified priority.
     */
    <E extends MailBoxEvent> EventSubscription subscribe(
            Class<E> eventType,
            EventPriority priority,
            Consumer<E> listener);

    /**
     * Dispatches an event to all matching listeners in priority order.
     *
     * @param event event instance to dispatch
     * @param <E>   event type
     * @return the dispatched event instance
     */
    <E extends MailBoxEvent> E post(E event);
}
