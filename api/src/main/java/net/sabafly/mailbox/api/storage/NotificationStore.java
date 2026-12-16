package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailUser;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for unread mail notification queues and per-user channel preferences.
 */
public interface NotificationStore {

    CompletableFuture<Void> deleteAllUserNotifications(MailUser user);

    CompletableFuture<List<StoredMail>> getAllUserNotifications(MailUser user);

    CompletableFuture<Map<UUID, Integer>> consumeUnreadNotificationCounts(Collection<UUID> userIds);

    CompletableFuture<Map<String, Boolean>> getUserNotificationPreferences(UUID userId);

    CompletableFuture<Void> setUserNotificationPreference(UUID userId, String channelId, boolean enabled);

    CompletableFuture<Boolean> clearUserNotificationPreference(UUID userId, String channelId);
}
