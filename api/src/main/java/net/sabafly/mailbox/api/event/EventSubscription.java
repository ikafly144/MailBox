package net.sabafly.mailbox.api.event;

/**
 * Handle representing an active listener registration on {@link EventBus}.
 */
public interface EventSubscription extends AutoCloseable {

    /**
     * Unregisters the associated listener. Idempotent.
     */
    void unsubscribe();

    /**
     * @return {@code true} if the listener is still registered
     */
    boolean isActive();

    @Override
    default void close() {
        unsubscribe();
    }
}
