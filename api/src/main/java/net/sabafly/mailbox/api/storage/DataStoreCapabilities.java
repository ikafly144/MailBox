package net.sabafly.mailbox.api.storage;

/**
 * Declares behavioral and functional capabilities of a {@link DataStore}.
 *
 * @param runsLocalScheduling       {@code true} if this node should run periodic master
 *                                  scheduling tasks locally, including COD expiration checks,
 *                                  expired COD return mail generation, and auto-send template
 *                                  delivery. Set to {@code false} on slave or proxy-backed
 *                                  nodes where a master store or external coordinator owns
 *                                  global periodic maintenance.
 * @param supportsPushNotifications {@code true} if {@link NotificationStore#subscribeNotifications}
 *                                  delivers real-time {@link NotificationEvent} updates via a
 *                                  pub/sub transport, allowing local unread-notification
 *                                  polling to be disabled. When {@code false}, the server
 *                                  polls {@link NotificationStore#consumeUnreadNotificationCounts}
 *                                  periodically for online players.
 * @param supportsTemplates         {@code true} if {@link DataStore#templates()} is present
 * @param supportsAnnouncements     {@code true} if {@link DataStore#announcements()} is present
 * @param supportsMetadataQuery     {@code true} if metadata-filtered mail queries are supported
 */
public record DataStoreCapabilities(
        boolean runsLocalScheduling,
        boolean supportsPushNotifications,
        boolean supportsTemplates,
        boolean supportsAnnouncements,
        boolean supportsMetadataQuery) {

    /**
     * Full standalone / master datastore capabilities (e.g. built-in H2 or MySQL):
     * runs local scheduling and uses periodic polling for unread notifications.
     */
    public static DataStoreCapabilities fullLocal() {
        return new DataStoreCapabilities(true, false, true, true, true);
    }

    /**
     * Full slave / proxy-backed datastore capabilities: delegates scheduling to a
     * master node and delivers real-time updates via push notifications.
     */
    public static DataStoreCapabilities fullProxy() {
        return new DataStoreCapabilities(false, true, true, true, true);
    }

    /**
     * Minimal core-only slave / proxy datastore capabilities (no local scheduling,
     * push notifications enabled, without templates, announcements, or metadata queries).
     */
    public static DataStoreCapabilities minimalProxy() {
        return new DataStoreCapabilities(false, true, false, false, false);
    }
}
