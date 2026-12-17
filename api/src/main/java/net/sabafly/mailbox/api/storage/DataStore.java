package net.sabafly.mailbox.api.storage;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous, modular storage backend for MailBox.
 *
 * <p>Operations are organized into IMAP-inspired functional stores:
 * required core stores ({@link #users()}, {@link #mails()},
 * {@link #attachments()}, {@link #notifications()}) and optional extended
 * stores ({@link #templates()}, {@link #announcements()}).
 *
 * <p>Minimum compliance for slave/proxy-backed datastores requires supporting inbox
 * operations for currently connected registered players and outbound mail delivery
 * by recipient address/UUID. Extended capabilities such as global user enumeration,
 * offline user access, metadata queries, templates, and announcements are declared via
 * {@link #capabilities()}.
 */
public interface DataStore extends AutoCloseable {

    int DEFAULT_PAGE_SIZE = 27;

    /**
     * @return unique provider identifier (e.g. {@code "h2"}, {@code "mysql"})
     */
    String id();

    /**
     * @return capability flags describing supported features and proxy semantics
     */
    DataStoreCapabilities capabilities();

    /**
     * Initializes connections, schemas, or remote sessions before serving requests.
     */
    CompletableFuture<Void> initialize();

    /**
     * Reloads backend configuration and/or connection pools.
     */
    CompletableFuture<Void> reload();

    /**
     * Asynchronously releases all resources held by this datastore.
     */
    CompletableFuture<Void> closeAsync();

    @Override
    default void close() {
        closeAsync().join();
    }

    /**
     * @return store for {@link net.sabafly.mailbox.api.model.MailUser} records
     */
    UserStore users();

    /**
     * @return store for mails, flags, metadata, COD transitions, and player stats
     */
    MailStore mails();

    /**
     * @return store for mail and template attachments
     */
    AttachmentStore attachments();

    /**
     * @return store for unread notification queues and per-user channel preferences
     */
    NotificationStore notifications();

    /**
     * @return optional store for reusable mail templates and auto-send tracking
     */
    default Optional<TemplateStore> templates() {
        return Optional.empty();
    }

    /**
     * @return optional store for broadcast template announcements
     */
    default Optional<AnnouncementStore> announcements() {
        return Optional.empty();
    }
}
