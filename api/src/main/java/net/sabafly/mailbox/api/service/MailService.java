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
import org.bukkit.entity.Player;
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
 */
public interface MailService {

    CompletableFuture<Mail> send(MailDraft draft);

    CompletableFuture<Optional<Mail>> findById(UUID mailId);

    CompletableFuture<Page<Mail>> queryInbox(MailUser owner, MailQuery query);

    CompletableFuture<Long> count(MailUser owner, ReadFilter readFilter);

    CompletableFuture<Mail> markRead(UUID mailId, boolean read);

    CompletableFuture<BulkOperationResult> markReadBulk(Collection<UUID> mailIds, boolean read);

    CompletableFuture<Boolean> claimAttachment(Player player, UUID mailId, UUID attachmentId);

    CompletableFuture<BulkClaimResult> claimAllAttachments(Player player, Collection<UUID> mailIds);

    CompletableFuture<Boolean> delete(UUID mailId, boolean force);

    CompletableFuture<BulkOperationResult> deleteBulk(Collection<UUID> mailIds, boolean skipWithUnclaimedAttachments);

    CompletableFuture<Mail> payCod(Player payer, UUID mailId);

    CompletableFuture<Mail> rejectCod(Player receiver, UUID mailId);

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
