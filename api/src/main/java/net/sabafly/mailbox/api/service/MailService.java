package net.sabafly.mailbox.api.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Asynchronous service for sending, querying, reading, claiming, and deleting
 * mails.
 *
 * <h2>Minimum API Guarantees</h2>
 * <p>All compliant {@link net.sabafly.mailbox.api.storage.DataStore} implementations
 * (including Plugin Messaging slave or proxy-backed stores) guarantee inbox operations
 * for currently connected {@link net.sabafly.mailbox.api.model.UserStatus#ACTIVE}
 * registered players, as well as sending mail initiated while a player is connected
 * (including to offline registered recipients via master-side address/UUID resolution
 * and validation).
 *
 * <p>Headless / non-player API operations when no players are connected to a slave
 * node (such as sending mail from a {@link net.sabafly.mailbox.api.model.PluginUser}
 * or {@link net.sabafly.mailbox.api.model.SystemUser} on an empty slave server) require
 * a player-independent transport (for example Valkey/Redis or direct database access)
 * and may fail on Plugin Messaging-only stores. Accessing arbitrary offline users'
 * mailboxes depends on
 * {@link net.sabafly.mailbox.api.storage.DataStoreCapabilities#supportsOfflineUserAccess()},
 * and metadata-filtered queries depend on
 * {@link net.sabafly.mailbox.api.storage.DataStoreCapabilities#supportsMetadataQuery()};
 * unsupported operations fail with
 * {@link net.sabafly.mailbox.api.exception.MailException.ErrorCode#UNSUPPORTED_OPERATION}.
 */
public interface MailService {

    CompletableFuture<Mail> send(MailDraft draft);

    CompletableFuture<Optional<Mail>> findById(UUID mailId);

    CompletableFuture<Page<Mail>> queryInbox(MailUser owner, MailQuery query);

    CompletableFuture<Long> count(MailUser owner, ReadFilter readFilter);

    CompletableFuture<Mail> markRead(UUID mailId, boolean read);

    CompletableFuture<BulkOperationResult> markReadBulk(Collection<UUID> mailIds, boolean read);

    CompletableFuture<Boolean> claimAttachment(UUID playerId, UUID mailId, UUID attachmentId);

    CompletableFuture<BulkClaimResult> claimAllAttachments(UUID playerId, Collection<UUID> mailIds);

    CompletableFuture<Boolean> delete(UUID mailId, boolean force);

    CompletableFuture<BulkOperationResult> deleteBulk(Collection<UUID> mailIds, boolean skipWithUnclaimedAttachments);

    CompletableFuture<Mail> payCod(UUID payerId, UUID mailId);

    CompletableFuture<Mail> rejectCod(UUID receiverId, UUID mailId);

    CompletableFuture<Mail> setMetadata(UUID mailId, Key key, String value);

    CompletableFuture<Mail> removeMetadata(UUID mailId, Key key);

    CompletableFuture<Mail> updateMetadata(UUID mailId, Consumer<MailMetadata.Builder> mutator);

    CompletableFuture<Page<Mail>> findByMetadata(
            Collection<MetadataFilter> filters,
            MailSort sort,
            int page,
            int pageSize);

    default CompletableFuture<Page<Mail>> findByMetadata(
            Key key,
            @Nullable String value,
            int page,
            int pageSize) {
        MetadataFilter filter = value == null ? MetadataFilter.hasKey(key) : MetadataFilter.equalsValue(key, value);
        return findByMetadata(List.of(filter), MailSort.NEWEST_FIRST, page, pageSize);
    }

    default CompletableFuture<Page<Mail>> findByMetadata(Key key, @Nullable String value) {
        return findByMetadata(key, value, 1, MailQuery.DEFAULT_PAGE_SIZE);
    }
}
