package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.exception.MailException;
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

    /**
     * Transitions a COD mail's status and optionally persists its return mail atomically
     * within a single transaction when supported by the backing store.
     *
     * <p>If the status transition does not match {@code expectedStatus}, no return mail
     * is created and {@code false} is returned. Transactional stores must roll back the
     * status transition if creating {@code returnMail} fails.</p>
     *
     * <p>The default implementation delegates to
     * {@link #transitionCodStatus(UUID, CodStatus, CodStatus, LocalDateTime, LocalDateTime)}
     * when {@code returnMail} is {@code null}, and fails with
     * {@link MailException.ErrorCode#UNSUPPORTED_OPERATION} when {@code returnMail} is
     * non-{@code null} to avoid non-atomic partial writes where the status transition commits
     * without persisting the return mail.</p>
     *
     * @param mailId         COD mail UUID
     * @param expectedStatus required current COD status
     * @param newStatus      target COD status
     * @param returnMail     optional return mail to create when the transition succeeds
     * @return {@code true} if the status transitioned (and {@code returnMail} was created if non-null)
     */
    default CompletableFuture<Boolean> cancelCodAndCreateReturnMail(
            UUID mailId,
            CodStatus expectedStatus,
            CodStatus newStatus,
            @Nullable StoredMail returnMail) {
        if (returnMail != null) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "cancelCodAndCreateReturnMail with returnMail requires an atomic MailStore implementation"));
        }
        return transitionCodStatus(mailId, expectedStatus, newStatus, null, null);
    }

    CompletableFuture<List<StoredMail>> getExpiredPendingCodMails(LocalDateTime now);

    /**
     * Returns pending COD mails sent by the given user ID.
     *
     * <p>Used during user unregistration to ensure outgoing pending COD mails are
     * detected and resolved before deleting the sender. Implementations that do not
     * support querying outgoing pending COD mails fail with
     * {@link MailException.ErrorCode#UNSUPPORTED_OPERATION} rather than silently
     * returning an empty list.</p>
     *
     * @param senderId sender user UUID
     * @return pending COD mails sent by {@code senderId}
     */
    default CompletableFuture<List<StoredMail>> getPendingCodMailsBySender(UUID senderId) {
        return CompletableFuture.failedFuture(MailException.unsupportedOperation("getPendingCodMailsBySender"));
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
