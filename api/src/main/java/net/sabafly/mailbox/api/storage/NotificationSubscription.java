package net.sabafly.mailbox.api.storage;

/**
 * Handle representing an active push-notification subscription on a {@link NotificationStore}.
 */
public interface NotificationSubscription extends AutoCloseable {

    /**
     * Shared inactive no-op subscription handle.
     */
    NotificationSubscription NOOP = new NotificationSubscription() {
        @Override
        public void unsubscribe() {
        }

        @Override
        public boolean isActive() {
            return false;
        }
    };

    /**
     * Cancels this subscription so the associated listener no longer receives events.
     * Implementations must be idempotent and thread-safe.
     */
    void unsubscribe();

    /**
     * @return {@code true} if this subscription is still active
     */
    boolean isActive();

    @Override
    default void close() {
        unsubscribe();
    }

    /**
     * Returns an inactive no-op subscription handle.
     *
     * @return a no-op subscription
     */
    static NotificationSubscription noop() {
        return NOOP;
    }
}
