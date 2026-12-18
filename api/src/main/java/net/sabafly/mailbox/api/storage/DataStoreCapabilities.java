package net.sabafly.mailbox.api.storage;

/**
 * Declares behavioral and functional capabilities of a {@link DataStore}.
 *
 * @param runsLocalScheduling           {@code true} if this node should run periodic master
 *                                      scheduling tasks locally, including COD expiration checks,
 *                                      expired COD return mail generation, and auto-send template
 *                                      delivery. Set to {@code false} on slave or proxy-backed
 *                                      nodes where a master store or external coordinator owns
 *                                      global periodic maintenance.
 * @param supportsPushNotifications     {@code true} if {@link NotificationStore#subscribeNotifications}
 *                                      delivers real-time {@link NotificationEvent} updates via a
 *                                      pub/sub transport, allowing local unread-notification
 *                                      polling to be disabled. When {@code false}, the server
 *                                      polls {@link NotificationStore#consumeUnreadNotificationCounts}
 *                                      periodically for online players.
 * @param supportsTemplates             {@code true} if {@link DataStore#templates()} is present
 * @param supportsAnnouncements         {@code true} if {@link DataStore#announcements()} is present
 * @param supportsMetadataQuery         {@code true} if metadata-filtered mail queries are supported
 * @param supportsGlobalUserEnumeration {@code true} if global user listing, search, and address
 *                                      enumeration ({@link UserStore#getAllUsers()},
 *                                      {@link UserStore#getAllUserAddresses()},
 *                                      {@link UserStore#queryUsers},
 *                                      {@link UserStore#countUsers},
 *                                      {@link UserStore#searchUserAddresses},
 *                                      {@link net.sabafly.mailbox.api.service.UserService#listAll()},
 *                                      {@link net.sabafly.mailbox.api.service.UserService#search},
 *                                      {@link net.sabafly.mailbox.api.service.UserService#searchAddresses})
 *                                      are supported
 * @param supportsOfflineUserAccess     {@code true} if arbitrary offline users and their mailboxes
 *                                      can be read from this store; when {@code false}, only
 *                                      connected registered players and player-connected outbound
 *                                      mail delivery (via master-side recipient resolution) are
 *                                      guaranteed, while headless 0-player slave operations require
 *                                      a player-independent transport such as Valkey/Redis
 */
public record DataStoreCapabilities(
        boolean runsLocalScheduling,
        boolean supportsPushNotifications,
        boolean supportsTemplates,
        boolean supportsAnnouncements,
        boolean supportsMetadataQuery,
        boolean supportsGlobalUserEnumeration,
        boolean supportsOfflineUserAccess) {

    /**
     * Full standalone / master datastore capabilities (e.g. built-in H2 or MySQL):
     * runs local scheduling, uses periodic polling, and supports all optional features
     * including global user enumeration and offline user access.
     */
    public static DataStoreCapabilities fullLocal() {
        return new DataStoreCapabilities(true, false, true, true, true, true, true);
    }

    /**
     * Full slave / proxy-backed datastore capabilities: delegates scheduling to a
     * master node, delivers real-time updates via push notifications, and supports
     * full query and user-access capabilities.
     */
    public static DataStoreCapabilities fullProxy() {
        return new DataStoreCapabilities(false, true, true, true, true, true, true);
    }

    /**
     * Minimal core-only slave / proxy datastore capabilities (e.g. Plugin Messaging):
     * no local scheduling, push notifications enabled, connected-player-driven minimum
     * guarantee without templates, announcements, metadata queries, global user
     * enumeration, or arbitrary offline user access.
     */
    public static DataStoreCapabilities minimalProxy() {
        return new DataStoreCapabilities(false, true, false, false, false, false, false);
    }
}
