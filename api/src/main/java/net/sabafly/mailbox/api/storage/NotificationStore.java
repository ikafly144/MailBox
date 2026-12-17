package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailUser;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Asynchronous store for unread mail notification queues, push subscriptions, and per-user
 * channel preferences.
 */
public interface NotificationStore {

    CompletableFuture<Void> deleteAllUserNotifications(MailUser user);

    CompletableFuture<List<StoredMail>> getAllUserNotifications(MailUser user);

    CompletableFuture<Map<UUID, Integer>> consumeUnreadNotificationCounts(Collection<UUID> userIds);

    CompletableFuture<Map<String, Boolean>> getUserNotificationPreferences(UUID userId);

    CompletableFuture<Void> setUserNotificationPreference(UUID userId, String channelId, boolean enabled);

    CompletableFuture<Boolean> clearUserNotificationPreference(UUID userId, String channelId);

    /**
     * Subscribes to real-time push notifications emitted by this store (or its backing
     * pub/sub transport, such as Redis or proxy plugin messaging).
     *
     * <p>Stores that declare {@link DataStoreCapabilities#supportsPushNotifications()} as
     * {@code true} must override this method to deliver {@link NotificationEvent}s to
     * {@code listener}. The listener may be invoked from any thread (such as a broker or I/O
     * thread); callers must ensure their listener is thread-safe and non-blocking.
     *
     * <p>The default implementation returns {@link NotificationSubscription#noop()} for
     * polling-based stores that do not support push delivery.
     *
     * @param listener consumer invoked when a notification event arrives
     * @return a subscription handle that cancels delivery when closed or unsubscribed
     */
    default NotificationSubscription subscribeNotifications(Consumer<NotificationEvent> listener) {
        Objects.requireNonNull(listener, "listener");
        return NotificationSubscription.noop();
    }
}
