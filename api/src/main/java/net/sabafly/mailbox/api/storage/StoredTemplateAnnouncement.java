package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable storage representation of a persisted template announcement.
 */
public record StoredTemplateAnnouncement(
        UUID id,
        @Nullable UUID templateId,
        String subject,
        String content,
        MailUser sender,
        List<StoredAttachment> attachments,
        double codPrice,
        MailMetadata metadata,
        LocalDateTime announcedAt,
        @Nullable LocalDateTime endAt,
        @Nullable LocalDateTime cancelledAt,
        long deliveredCount) {

    public StoredTemplateAnnouncement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(sender, "sender");
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        metadata = metadata == null ? MailMetadata.empty() : metadata;
        Objects.requireNonNull(announcedAt, "announcedAt");
        deliveredCount = Math.max(0L, deliveredCount);
    }
}
