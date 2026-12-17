package net.sabafly.mailbox.api.storage;

/**
 * Declares behavioral and functional capabilities of a {@link DataStore}.
 *
 * @param isProxy               {@code true} if this store is backed by a remote proxy
 *                              or relay (e.g. Velocity/BungeeCord) where local server
 *                              periodic batch jobs (COD expiration, auto-send templates,
 *                              announcements, unread polling) should be suppressed.
 *                              When {@code true}, the proxy or external coordinator is
 *                              responsible for running global periodic maintenance,
 *                              including COD expiration checks and expired COD return
 *                              mail generation.
 * @param supportsTemplates     {@code true} if {@link DataStore#templates()} is present
 * @param supportsAnnouncements {@code true} if {@link DataStore#announcements()} is present
 * @param supportsMetadataQuery {@code true} if metadata-filtered mail queries are supported
 */
public record DataStoreCapabilities(
        boolean isProxy,
        boolean supportsTemplates,
        boolean supportsAnnouncements,
        boolean supportsMetadataQuery) {

    /**
     * Full local datastore capabilities (H2, MySQL, etc.).
     */
    public static DataStoreCapabilities fullLocal() {
        return new DataStoreCapabilities(false, true, true, true);
    }

    /**
     * Full proxy-backed datastore capabilities.
     */
    public static DataStoreCapabilities fullProxy() {
        return new DataStoreCapabilities(true, true, true, true);
    }

    /**
     * Minimal core-only proxy datastore capabilities (without templates/announcements).
     */
    public static DataStoreCapabilities minimalProxy() {
        return new DataStoreCapabilities(true, false, false, false);
    }
}
