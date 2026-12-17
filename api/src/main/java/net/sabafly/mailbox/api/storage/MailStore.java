package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for persisted mails, read flags, metadata, COD status
 * transitions, and inbox statistics.
 */
public interface MailStore {

    default CompletableFuture<List<StoredMail>> getMails(MailUser user, TriState read, int page) {
        return getMails(user, read, DataStore.DEFAULT_PAGE_SIZE, (page - 1) * DataStore.DEFAULT_PAGE_SIZE);
    }

    default CompletableFuture<List<StoredMail>> getAllMails(MailUser user, TriState read) {
        return getMails(user, read, Integer.MAX_VALUE, 0);
    }

    CompletableFuture<List<StoredMail>> getMails(MailUser user, TriState read, int limit, int offset);

    CompletableFuture<List<StoredMail>> queryMails(MailUser owner, MailQuery query);

    CompletableFuture<Long> countMails(MailUser owner, MailQuery query);

    CompletableFuture<Integer> countMails(MailUser user, TriState read);

    CompletableFuture<Optional<StoredMail>> getMail(UUID id);

    CompletableFuture<List<StoredMail>> getMailsByIds(Collection<UUID> ids);

    CompletableFuture<Void> createMail(StoredMail mail);

    CompletableFuture<Void> updateMail(StoredMail mail);

    CompletableFuture<Void> updateMailContent(UUID mailId, String subject, String content);

    CompletableFuture<Integer> markMailsRead(Collection<UUID> ids, boolean read);

    CompletableFuture<Void> deleteMail(UUID mailId);

    CompletableFuture<Integer> deleteMails(Collection<UUID> ids);

    CompletableFuture<Boolean> transitionCodStatus(
            UUID mailId,
            CodStatus expectedStatus,
            CodStatus newStatus,
            @Nullable LocalDateTime paidAt,
            @Nullable LocalDateTime requireNotExpiredAt);

    CompletableFuture<List<StoredMail>> getExpiredPendingCodMails(LocalDateTime now);

    /**
     * Returns pending COD mails sent by the given user ID.
     *
     * <p>Used during user unregistration to ensure outgoing pending COD mails are
     * detected and resolved before deleting the sender.</p>
     *
     * @param senderId sender user UUID
     * @return pending COD mails sent by {@code senderId}
     */
    default CompletableFuture<List<StoredMail>> getPendingCodMailsBySender(UUID senderId) {
        return CompletableFuture.completedFuture(List.of());
    }

    CompletableFuture<Map<UUID, MailMetadata>> getMailMetadataBatch(Collection<UUID> mailIds);

    CompletableFuture<Void> setMailMetadata(UUID mailId, Key key, String value);

    CompletableFuture<Boolean> removeMailMetadata(UUID mailId, Key key);

    CompletableFuture<Void> replaceMailMetadata(UUID mailId, MailMetadata metadata);

    CompletableFuture<List<StoredMail>> queryMailsByMetadata(
            List<MetadataFilter> filters, MailSort sort, int page, int pageSize);

    CompletableFuture<Long> countMailsByMetadata(List<MetadataFilter> filters);

    CompletableFuture<LoginNotificationSummary> getLoginNotificationSummary(MailUser user);

    CompletableFuture<PlayerMailStats> getPlayerMailStats(UUID userId);
}
