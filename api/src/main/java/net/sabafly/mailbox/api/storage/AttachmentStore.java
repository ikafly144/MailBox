package net.sabafly.mailbox.api.storage;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for mail and template attachments.
 */
public interface AttachmentStore {

    CompletableFuture<Void> createMailAttachment(UUID mailId, StoredAttachment attachment);

    CompletableFuture<Void> deleteMailAttachment(UUID mailId, UUID attachmentId);

    CompletableFuture<Boolean> deleteMailAttachmentById(UUID mailId, UUID attachmentId);

    CompletableFuture<Void> deleteAllMailAttachments(UUID mailId);

    CompletableFuture<Void> updateMailAttachment(UUID mailId, StoredAttachment attachment);

    CompletableFuture<Void> setMailAttachmentOpened(UUID attachmentId, boolean opened);

    CompletableFuture<Boolean> tryClaimMailAttachment(UUID attachmentId);

    CompletableFuture<List<StoredAttachment>> getMailAttachments(UUID mailId);

    CompletableFuture<Map<UUID, List<StoredAttachment>>> getMailAttachmentsBatch(Collection<UUID> mailIds);

    CompletableFuture<Optional<StoredAttachment>> getMailAttachment(UUID id);

    CompletableFuture<Void> resetMailAttachmentsReceiveTime(UUID mailId, LocalDateTime receiveTime);

    CompletableFuture<Boolean> resetMailAttachment(
            UUID mailId,
            UUID attachmentId,
            boolean received,
            LocalDateTime receiveTime,
            @Nullable Duration expireDuration);

    CompletableFuture<Integer> resetAllMailAttachments(UUID mailId, LocalDateTime receiveTime);

    CompletableFuture<Void> createTemplateAttachment(UUID templateId, StoredAttachment attachment);

    CompletableFuture<Void> deleteTemplateAttachment(UUID templateId, UUID attachmentId);

    CompletableFuture<Void> deleteAllTemplateAttachments(UUID templateId);

    CompletableFuture<Void> updateTemplateAttachment(UUID templateId, StoredAttachment attachment);

    CompletableFuture<List<StoredAttachment>> getTemplateAttachments(UUID templateId);

    CompletableFuture<Optional<StoredAttachment>> getTemplateAttachment(UUID id);
}
